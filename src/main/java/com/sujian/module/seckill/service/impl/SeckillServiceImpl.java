package com.sujian.module.seckill.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sujian.common.constant.RedisKey;
import com.sujian.common.exception.BizException;
import com.sujian.common.util.UserContext;
import com.sujian.module.order.entity.Order;
import com.sujian.module.order.mapper.OrderMapper;
import com.sujian.module.product.entity.Sku;
import com.sujian.module.product.entity.Spu;
import com.sujian.module.product.mapper.SkuMapper;
import com.sujian.module.product.mapper.SpuMapper;
import com.sujian.module.seckill.dto.SeckillActivityVO;
import com.sujian.module.seckill.dto.SeckillCreateRequest;
import com.sujian.module.seckill.dto.SeckillGrabVO;
import com.sujian.module.seckill.dto.SeckillOrderVO;
import com.sujian.module.seckill.entity.SeckillActivity;
import com.sujian.module.seckill.entity.SeckillOrder;
import com.sujian.module.seckill.mapper.SeckillActivityMapper;
import com.sujian.module.seckill.mapper.SeckillOrderMapper;
import com.sujian.module.seckill.mq.SeckillOrderMessage;
import com.sujian.module.seckill.mq.SeckillOrderProducer;
import com.sujian.module.seckill.service.SeckillService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RedissonClient;
import org.redisson.api.RateType;
import org.redisson.api.RateIntervalUnit;
import org.springframework.beans.BeanUtils;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 秒杀服务实现类（P3 核心模块）
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本类实现了秒杀链路的完整业务逻辑，是 P3 阶段的核心代码。
 *
 * 秒杀链路完整流程（⚠️ 请反复背诵）：
 *   管理端：
 *     1. POST /api/admin/seckill        → createActivity()       [插入DB, status=0]
 *     2. POST /api/admin/seckill/preheat/{id} → preheat()       [写Redis + UPDATE status=1]
 *
 *   用户端：
 *     3. GET  /api/seckill/list         → listActive()          [查DB + Redis实时库存]
 *     4. POST /api/seckill/grab         → grab()                [限流→Lua原子扣库存→发MQ]
 *     5. GET  /api/seckill/my-orders    → myOrders()            [查seckill_order + 拼装VO]
 *
 *   异步建单（SeckillOrderConsumer，由MQ触发）：
 *     6. 收到MQ消息 → INSERT seckill_order(status=0) → 插orders/order_item → UPDATE seckill_order(status=1)
 *     7. 发延迟消息(30min后超时取消)
 *
 *   超时取消（OrderTimeoutConsumer，由死信队列触发）：
 *     8. 收到死信消息 → 查seckill_order WHERE order_id=? → 若存在则INCR秒杀库存+UPDATE status=2
 *
 *   定时清理（本类 @Scheduled）：
 *     9. 每分钟执行 → 查 end_time<=now AND status=1 → SET stock=0 + DEL user Set + UPDATE status=2
 *
 * ⚠️ 关键设计思想：
 *   - Redis 是主数据源（库存/已购标记），DB 是兜底数据源
 *   - Lua 脚本保证"判重+扣库存+标记已购"原子性，防止超卖
 *   - MQ 解耦"抢购成功"和"正式建单"，削峰填谷
 * </pre>
 *
 * <p><b>⚠️ 常见坑预警：</b></p>
 * <pre>
 * 1. ThreadLocal 线程隔离：Consumer 和 Scheduled 线程没有 UserContext，
 *    不能调用 UserContext.get()，必须从消息体/参数中获取 userId。
 *
 * 2. 金额精度：seckillPrice 全程用 BigDecimal，禁止 double。
 *    setScale(2, RoundingMode.HALF_UP) 用于金额格式化。
 *
 * 3. 乐观锁防重复预热：preheatById() SQL 带 "AND status=0" 条件，
 *    确保并发预热时只有一个成功。
 *
 * 4. Lua 脚本返回值处理：
 *    result=1  → 抢购成功，发MQ建单
 *    result=0  → 用户已参与，直接返回失败提示（不抛异常）
 *    result=-1 → 库存不足，直接返回失败提示（不抛异常）
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SeckillServiceImpl implements SeckillService {

    // ==================== 依赖注入（构造器注入，Lombok @RequiredArgsConstructor） ====================

    private final SeckillActivityMapper activityMapper;
    private final SeckillOrderMapper seckillOrderMapper;
    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;
    private final OrderMapper orderMapper;

    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;
    private final ObjectMapper objectMapper;
    private final SeckillOrderProducer seckillOrderProducer;

    // ==================== 1. 管理端：创建活动 ====================

    /**
     * 创建秒杀活动（管理端接口）
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 1. 校验顺序：先查 SPU → 再查 SKU → 再校验价格/时间/库存
     *    不要跳步！如果跳过 SPU 校验直接查 SKU，可能拿到不属于该 SPU 的 SKU。
     *
     * 2. 秒杀价必须 < 原价：这是"秒杀"的定义，否则变成了"加价卖"。
     *    BigDecimal 比较用 compareTo()，不要用 equals()！
     *    seckillPrice.compareTo(sku.getPrice()) >= 0 说明秒杀价 >= 原价，非法。
     *
     * 3. totalStock 不能超过 sku.stock：防止创建"虚假库存"活动。
     *    ⚠️ 注意：这里用的是 sku.stock（DB中的商品总库存），不是活动库存。
     *
     * 4. startTime 必须 > now：创建活动后不能立刻就能抢（除非是"立即秒杀"场景，暂不支持）。
     *    正确做法：创建活动后 status=0（未开始），到 startTime 时由管理员预热。
     * </pre>
     *
     * <p><b>💡 为什么创建后 status=0（未开始）而不是 status=1？</b></p>
     * <pre>
     * 管理端可能在活动开始前很久就创建好活动。
     * 如果创建后立即 status=1，用户可能提前看到活动并尝试抢购。
     * 预热接口（preheat）是管理员主动"激活"活动的操作，
     * 与"创建"解耦，方便控制活动上线时机。
     * </pre>
     */
    @Override
    public SeckillActivityVO createActivity(SeckillCreateRequest request) {
        // ⚠️ 步骤1：校验 SPU 是否存在
        Spu spu = spuMapper.selectById(request.getSpuId());
        if (spu == null) {
            throw new BizException("SPU不存在，spuId=" + request.getSpuId());
        }

        // ⚠️ 步骤2：校验 SKU 是否存在，且属于该 SPU
        Sku sku = skuMapper.selectById(request.getSkuId());
        if (sku == null) {
            throw new BizException("SKU不存在，skuId=" + request.getSkuId());
        }
        if (!sku.getSpuId().equals(request.getSpuId())) {
            throw new BizException("SKU不属于指定的SPU，skuId=" + request.getSkuId()
                    + ", spuId=" + request.getSpuId());
        }

        // ⚠️ 步骤3：校验时间区间合法
        if (request.getStartTime() == null || request.getEndTime() == null) {
            throw new BizException("开始时间和结束时间不能为空");
        }
        if (!request.getStartTime().isBefore(request.getEndTime())) {
            throw new BizException("开始时间必须早于结束时间");
        }
        if (!request.getStartTime().isAfter(LocalDateTime.now())) {
            throw new BizException("活动开始时间必须在未来");
        }

        // ⚠️ 步骤4：校验秒杀价 < 原价（核心业务规则）
        if (request.getSeckillPrice().compareTo(sku.getPrice()) >= 0) {
            throw new BizException("秒杀价格必须低于原价，秒杀价=" + request.getSeckillPrice()
                    + ", 原价=" + sku.getPrice());
        }

        // ⚠️ 步骤5：校验 totalStock 不超过 SKU 实际库存
        if (request.getTotalStock() > sku.getStock()) {
            throw new BizException("活动库存不能超过商品实际库存，活动库存=" + request.getTotalStock()
                    + ", 商品库存=" + sku.getStock());
        }

        // ⚠️ 步骤6：组装活动实体，status=0（未开始），available_stock=total_stock
        SeckillActivity activity = new SeckillActivity();
        activity.setSpuId(request.getSpuId());
        activity.setSkuId(request.getSkuId());
        activity.setActivityName(request.getActivityName());
        // 金额处理：保留两位小数，四舍五入（符合金融计算规范）
        activity.setSeckillPrice(request.getSeckillPrice()
                .setScale(2, RoundingMode.HALF_UP));
        activity.setTotalStock(request.getTotalStock());
        activity.setAvailableStock(request.getTotalStock()); // 初始可用库存 = 总库存
        activity.setStartTime(request.getStartTime());
        activity.setEndTime(request.getEndTime());
        activity.setStatus(0); // 0=未开始（需预热后才能抢购）

        // ⚠️ 步骤7：插入数据库，MyBatis-Plus 自动回填 id（@TableId(type=IdType.AUTO)）
        activityMapper.insert(activity);
        log.info("[秒杀活动] 创建成功 activityId={}, spuId={}, skuId={}, price={}",
                activity.getId(), request.getSpuId(), request.getSkuId(),
                request.getSeckillPrice());

        // ⚠️ 步骤8：查询 SPU 信息，拼装 VO 返回（seckill_activity 只存 spuId，不存 spuName/image）
        Spu querySpu = spuMapper.selectById(activity.getSpuId());
        SeckillActivityVO vo = new SeckillActivityVO();
        BeanUtils.copyProperties(activity, vo);
        if (querySpu != null) {
            vo.setSpuName(querySpu.getName());
            vo.setSpuImage(querySpu.getImage());
        }
        return vo;
    }

    // ==================== 2. 管理端：预热 ====================

    /**
     * 预热秒杀活动（管理端接口）
     *
     * <p><b>⚠️ 易错点（乐观锁）：</b></p>
     * <pre>
     * 必须用 "AND status = 0" 条件更新，防止重复预热：
     *   UPDATE seckill_activity SET status = 1 WHERE id = ? AND status = 0
     *
     * 不加条件的 UPDATE 问题：
     *   两次并发调用都成功 → Redis stock 被覆盖写两次 → available_stock 重置为 totalStock ❌
     *
     * 加条件的 UPDATE（正确做法）：
     *   第一次：status=0 满足 → 更新成功（影响行数=1）✅
     *   第二次：status 已改为 1 → 条件不满足 → 更新失败（影响行数=0）✅
     *
     * 这就是"乐观锁"的思想：假设不会冲突，通过条件判断来防止并发问题。
     * </pre>
     *
     * <p><b>💡 预热的三件事：</b></p>
     * <pre>
     * 1. Redis SET seckill:stock:{id} = availableStock
     *    为什么用 String 而不是 Number？StringRedisTemplate 的 value 是 String 类型，
     *    DECR/INCR 命令对 String 值自动做数字转换，最节省存储空间。
     *
     * 2. Redis SET seckill:activity:{id} = JSON
     *    供抢购时快速读取活动信息（避免每次都查 DB）。
     *    注意：这个 Key 只在活动进行中有效，活动结束后由定时任务清理。
     *
     * 3. DB UPDATE status=1 WHERE id=? AND status=0
     *    乐观锁更新，确保只有一个预热操作成功。
     * </pre>
     *
     * <p><b>⚠️ 预热失败的处理：</b></p>
     * <pre>
     * 如果影响行数=0，说明活动已被预热或已结束。
     * 这里选择抛 BizException 而不是静默返回，
     * 因为管理端需要明确知道预热是否成功，便于排查问题。
     * </pre>
     */
    @Override
    public void preheat(Long activityId) {
        // ⚠️ 步骤1：查活动，校验 status=0（只有未开始的活动才允许预热）
        SeckillActivity activity = activityMapper.selectById(activityId);
        if (activity == null) {
            throw new BizException("活动不存在，activityId=" + activityId);
        }
        if (activity.getStatus() != 0) {
            // ⚠️ 注意：status=1（进行中）或 status=2（已结束）都不允许预热
            throw new BizException("活动状态异常，当前状态=" + activity.getStatus()
                    + "，只有未开始的活动才能预热");
        }

        // ⚠️ 步骤2：Redis SET seckill:stock:{id} = availableStock
        // 初始值 = total_stock（活动总库存），后续抢购时 DECR 递减
        stringRedisTemplate.opsForValue().set(
                RedisKey.SECKILL_STOCK_PREFIX + activityId,
                String.valueOf(activity.getAvailableStock()));
        log.info("[秒杀预热] 已写入Redis库存 key={} value={}",
                RedisKey.SECKILL_STOCK_PREFIX + activityId, activity.getAvailableStock());

        // ⚠️ 步骤3：Redis SET seckill:activity:{id} = 活动JSON
        // 供抢购接口快速读取活动信息，避免每次都查DB
        try {
            String activityJson = objectMapper.writeValueAsString(activity);
            stringRedisTemplate.opsForValue().set(
                    RedisKey.SECKILL_ACT_PREFIX + activityId,
                    activityJson);
            log.info("[秒杀预热] 已写入活动JSON key={}", RedisKey.SECKILL_ACT_PREFIX + activityId);
        } catch (JsonProcessingException e) {
            log.error("[秒杀预热] 活动JSON序列化失败 activityId={}", activityId, e);
            throw new BizException("活动数据序列化失败");
        }

        // ⚠️ 步骤4：DB UPDATE status=1 WHERE id=? AND status=0（乐观锁防重复预热）
        int rows = activityMapper.preheatById(activityId);
        if (rows == 0) {
            // ⚠️ 关键：更新失败说明活动已被预热或已结束，清除刚写入的Redis数据（防止脏数据）
            stringRedisTemplate.delete(RedisKey.SECKILL_STOCK_PREFIX + activityId);
            stringRedisTemplate.delete(RedisKey.SECKILL_ACT_PREFIX + activityId);
            throw new BizException("活动预热失败，可能已被预热或已结束");
        }
        log.info("[秒杀预热] 预热成功 activityId={}", activityId);
    }

    // ==================== 3. 管理端：列表查询 ====================

    /**
     * 管理端分页查询秒杀活动列表
     *
     * <p><b>💡 为什么管理端需要分页？</b></p>
     * <pre>
     * 管理端可能有很多秒杀活动（历史活动 + 进行中活动），
     * 全量返回会导致响应体积过大、前端渲染卡顿。
     * 分页是后台管理系统的标准做法。
     *
     * MyBatis-Plus 的 IPage<T> 同时包含：
     *   - records：当前页数据列表
     *   - total：总记录数（用于前端计算总页数）
     *   - current：当前页码
     *   - size：每页条数
     * </pre>
     *
     * <p><b>⚠️ status=null 表示查全部，不为null时按状态筛选：</b></p>
     * <pre>
     * MyBatis-Plus 的 <if> 标签实现动态 SQL：
     *   <if test='status != null'>AND status = #{status}</if>
     *   当 status=null 时，不追加条件，查出所有记录。
     * </pre>
     */
    @Override
    public IPage<SeckillActivityVO> adminList(int page, int size, Integer status) {
        // ⚠️ 分页参数：current 从 1 开始（不是 0），与前端约定一致
        Page<SeckillActivity> pageInfo = new Page<>(page, size);
        IPage<SeckillActivity> result = activityMapper.adminList(pageInfo, status);

        // ⚠️ 转换为 VO（需要拼装 spuName/spuImage）
        List<SeckillActivityVO> voList = new ArrayList<>();
        for (SeckillActivity activity : result.getRecords()) {
            SeckillActivityVO vo = new SeckillActivityVO();
            BeanUtils.copyProperties(activity, vo);
            // 查 SPU 拿展示信息（快照）
            Spu spu = spuMapper.selectById(activity.getSpuId());
            if (spu != null) {
                vo.setSpuName(spu.getName());
                vo.setSpuImage(spu.getImage());
            }
            voList.add(vo);
        }

        // 组装返回结果（保持分页信息）
        IPage<SeckillActivityVO> voPage = new Page<>();
        voPage.setCurrent(result.getCurrent());
        voPage.setSize(result.getSize());
        voPage.setTotal(result.getTotal());
        voPage.setRecords(voList);
        return voPage;
    }

    // ==================== 4. 管理端：修改状态 ====================

    /**
     * 管理员手动修改活动状态
     *
     * <p><b>⚠️ 易错点：修改状态时必须同步清理 Redis！</b></p>
     * <pre>
     * 如果只改 DB 状态而不清理 Redis：
     *   - 活动 status=1（进行中）→ 管理员改为 status=2（已结束）
     *   - 但 Redis seckill:stock:{id} 还有库存值
     *   - 用户仍能通过 Lua 脚本抢到库存 → 库存泄漏 ❌
     *
     * 正确做法：先清 Redis，再改 DB（防止并发窗口期用户还能抢到）
     * </pre>
     *
     * <p><b>💡 哪些状态转换是合法的？</b></p>
     * <pre>
     * 0 → 1：预热（由 preheat() 方法处理，本方法不处理此转换）
     * 0 → 2：管理员下架未开始的活动
     * 1 → 0：理论上不应该，但保留灵活性（异常重置）
     * 1 → 2：管理员手动结束进行中的活动
     * 2 → 0/1：理论上不应该，但保留灵活性
     *
     * 本方法不做合法性校验，完全信任管理员操作（低频场景）。
     * </pre>
     */
    @Override
    public void updateStatus(Long activityId, Integer status) {
        // ⚠️ 步骤1：检查活动是否存在
        SeckillActivity activity = activityMapper.selectById(activityId);
        if (activity == null) {
            throw new BizException("活动不存在，activityId=" + activityId);
        }

        // ⚠️ 步骤2：清理 Redis（先清 Redis，再改 DB，防并发窗口期）
        stringRedisTemplate.delete(RedisKey.SECKILL_STOCK_PREFIX + activityId);
        stringRedisTemplate.delete(RedisKey.SECKILL_USER_PREFIX + activityId);
        stringRedisTemplate.delete(RedisKey.SECKILL_ACT_PREFIX + activityId);
        log.info("[秒杀活动] 清理Redis key={} key={} key={}",
                RedisKey.SECKILL_STOCK_PREFIX + activityId,
                RedisKey.SECKILL_USER_PREFIX + activityId,
                RedisKey.SECKILL_ACT_PREFIX + activityId);

        // ⚠️ 步骤3：更新 DB 状态
        int rows = activityMapper.updateStatus(activityId, status);
        if (rows == 0) {
            throw new BizException("活动状态更新失败，可能活动不存在");
        }
        log.info("[秒杀活动] 状态更新成功 activityId={} status={} → {}",
                activityId, activity.getStatus(), status);
    }

    // ==================== 5. 管理端：删除活动 ====================

    /**
     * 管理端删除秒杀活动（物理删除）
     *
     * <p><b>⚠️ 易错点（删除时的 Redis 清理）：</b></p>
     * <pre>
     * 删除活动必须同步清理关联的 Redis Key：
     *   1. DEL seckill:stock:{id}     （库存 key）
     *   2. DEL seckill:user:{id}      （已购用户集合）
     *   3. DEL seckill:activity:{id}  （活动 JSON key，如果有）
     *
     * 不清理的后果：
     *   - 用户仍能从 Redis 抢到库存（DB 已删除，但 Redis 还有数据）
     *   - 僵尸 Key 占用 Redis 内存
     *
     * ⚠️ 顺序：先删 Redis，再删 DB（防并发窗口期用户还能抢到）
     * </pre>
     *
     * <p><b>⚠️ 易错点（不能删除进行中的活动）：</b></p>
     * <pre>
     * 如果活动正在进行中（status=1），用户可能正在抢购。
     * 此时删除会导致：
     *   1. 用户抢购成功后，找不到对应活动 → 建单异常
     *   2. 已抢购的用户看到"活动不存在"的错误提示 → 用户体验极差
     *
     * 正确做法：只允许删除 status=0（未开始）或 status=2（已结束）的活动。
     * </pre>
     */
    @Override
    public void deleteActivity(Long activityId) {
        // ⚠️ 步骤1：检查活动是否存在
        SeckillActivity activity = activityMapper.selectById(activityId);
        if (activity == null) {
            throw new BizException("活动不存在，activityId=" + activityId);
        }

        // ⚠️ 步骤2：校验不允许删除进行中的活动
        if (activity.getStatus() == 1) {
            throw new BizException("进行中的活动不能删除，请先结束活动");
        }

        // ⚠️ 步骤3：先删 Redis，再删 DB（防并发窗口期）
        stringRedisTemplate.delete(RedisKey.SECKILL_STOCK_PREFIX + activityId);
        stringRedisTemplate.delete(RedisKey.SECKILL_USER_PREFIX + activityId);
        stringRedisTemplate.delete(RedisKey.SECKILL_ACT_PREFIX + activityId);
        log.info("[秒杀活动] 已清理Redis activityId={}", activityId);

        // ⚠️ 步骤4：物理删除 DB 记录
        activityMapper.deleteById(activityId);
        log.info("[秒杀活动] 删除成功 activityId={}", activityId);
    }

    // ==================== 6. 用户端：活动列表 ====================

    /**
     * 查询进行中（status=1）的秒杀活动列表
     *
     * <p><b>⚠️ 易错点：为什么不直接用 DB available_stock 展示剩余库存？</b></p>
     * <pre>
     * 预热后，库存扣减完全走 Redis（DECR seckill:stock:{id}），
     * DB 的 available_stock 不会实时更新。
     * 所以 DB 中的 available_stock = total_stock（预热时的初始值），
     * 永远不准确！
     *
     * 正确做法：从 Redis 读取实时库存：
     *   String redisStock = stringRedisTemplate.opsForValue().get("seckill:stock:" + id);
     *   int displayStock = redisStock != null ? Integer.parseInt(redisStock) : activity.getAvailableStock();
     *
     * 如果 Redis Key 不存在（如预热前），兜底返回 DB 中的 available_stock。
     * </pre>
     *
     * <p><b>💡 为什么要拼装 spuName/spuImage？</b></p>
     * <pre>
     * SeckillActivityVO 包含 spuName 和 spuImage 字段，
     * 这些来自 spu 表，但 seckill_activity 表只存了 spu_id。
     * 所以需要在 Service 层根据 spuId 查出 SPU 信息，拼入 VO。
     *
     * 为什么不在 SQL 里 JOIN？
     *   1. 保持 Mapper 层纯净（只负责单表操作）
     *   2. 避免 N+1 查询：先查出所有活动，再批量查 SPU（用 IN 查询）
     *   3. 易于缓存：SPU 信息可以单独缓存，不随活动列表一起变化
     * </pre>
     */
    @Override
    public List<SeckillActivityVO> listActive() {
        // ⚠️ 步骤1：查 DB 中 status=1 的活动列表（按 start_time 升序，最早的排在前面）
        List<SeckillActivity> activities = activityMapper.selectList(
                new LambdaQueryWrapper<SeckillActivity>()
                        .eq(SeckillActivity::getStatus, 1)
                        .orderByAsc(SeckillActivity::getStartTime));

        if (activities == null || activities.isEmpty()) {
            return Collections.emptyList();
        }

        // ⚠️ 步骤2：批量查 SPU（一次 IN 查询，避免 N+1）
        List<Long> spuIds = activities.stream()
                .map(SeckillActivity::getSpuId)
                .distinct()
                .collect(Collectors.toList());
        Map<Long, Spu> spuMap = spuMapper.selectBatchIds(spuIds).stream()
                .collect(Collectors.toMap(Spu::getId, s -> s, (a, b) -> a));

        // ⚠️ 步骤3：组装 VO，从 Redis 读取实时库存
        List<SeckillActivityVO> result = new ArrayList<>();
        for (SeckillActivity activity : activities) {
            SeckillActivityVO vo = new SeckillActivityVO();
            BeanUtils.copyProperties(activity, vo);

            // 拼装 SPU 信息
            Spu spu = spuMap.get(activity.getSpuId());
            if (spu != null) {
                vo.setSpuName(spu.getName());
                vo.setSpuImage(spu.getImage());
            }

            // ⚠️ 关键：从 Redis 读取实时库存覆盖 availableStock
            String redisStock = stringRedisTemplate.opsForValue()
                    .get(RedisKey.SECKILL_STOCK_PREFIX + activity.getId());
            if (redisStock != null) {
                vo.setAvailableStock(Integer.parseInt(redisStock));
            }
            // 如果 Redis 没有值（预热前），保持 DB 中的 availableStock

            result.add(vo);
        }
        return result;
    }

    // ==================== 7. 用户端：活动详情 ====================

    /**
     * 查询单个秒杀活动详情
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 如果 activityId 不存在 → 抛出 BizException("活动不存在")
     * 不要返回 null！null 会让前端出现 NullPointerException，
     * 而 BizException 会被 GlobalExceptionHandler 统一处理，返回友好的错误响应。
     * </pre>
     *
     * <p><b>💡 与 listActive() 的区别：</b></p>
     * <pre>
     * listActive()：批量查询，只返回 status=1 的活动
     * getDetail()：单个查询，可查任意 status 的活动（管理端也可能用）
     * </pre>
     */
    @Override
    public SeckillActivityVO getDetail(Long activityId) {
        // ⚠️ 步骤1：查活动
        SeckillActivity activity = activityMapper.selectById(activityId);
        if (activity == null) {
            throw new BizException("活动不存在，activityId=" + activityId);
        }

        // ⚠️ 步骤2：查 SPU
        Spu spu = spuMapper.selectById(activity.getSpuId());

        // ⚠️ 步骤3：组装 VO
        SeckillActivityVO vo = new SeckillActivityVO();
        BeanUtils.copyProperties(activity, vo);
        if (spu != null) {
            vo.setSpuName(spu.getName());
            vo.setSpuImage(spu.getImage());
        }

        // ⚠️ 步骤4：从 Redis 读取实时库存（如果有的话）
        String redisStock = stringRedisTemplate.opsForValue()
                .get(RedisKey.SECKILL_STOCK_PREFIX + activityId);
        if (redisStock != null) {
            vo.setAvailableStock(Integer.parseInt(redisStock));
        }

        return vo;
    }

    // ==================== 8. 用户端：抢购（核心！⚠️⚠️⚠️） ====================

    /**
     * 用户秒杀抢购（P3 核心方法 ⚠️）
     *
     * <p><b>💡 完整流程：</b></p>
     * <ol>
     *   <li><b>Redisson 限流</b>：限制单活动每秒最多 200 次请求，超限返回"系统繁忙"</li>
     *   <li><b>活动状态校验</b>：查活动 status=1 且在 [startTime, endTime] 时间内</li>
     *   <li><b>Lua 原子脚本</b>：SISMEMBER 判重 + GET/DECR 扣库存 + SADD 标记已购，三合一原子操作</li>
     *   <li><b>结果处理</b>：
     *       <ul>
     *         <li>result=1 → 抢购成功：发 MQ 消息 → 返回 success=true</li>
     *         <li>result=0 → 已参与过：返回 success=false, message="您已经参与过本次秒杀"</li>
     *         <li>result=-1 → 库存不足：返回 success=false, message="库存不足"</li>
     *       </ul>
     *   <li><b>异常处理</b>：任何异常返回 success=false, message="系统繁忙，请稍后再试"</li>
     * </ol>
     *
     * <p><b>⚠️ 限流为什么用 Redisson 而不是自定义计数器？</b></p>
     * <pre>
     * 自定义计数器的问题：
     *   1. 需要自己实现滑动窗口/固定窗口算法
     *   2. 分布式环境下需要分布式锁，复杂度高
     *   3. 边界情况（并发窗口）容易出错
     *
     * Redisson RateLimiter 的优势：
     *   1. 原生支持令牌桶算法，无需自己实现
     *   2. 基于 Redis 分布式实现，天然支持多实例部署
     *   3. trySetRate() 保证限流器只创建一次，重复调用不重置
     *   4. tryAcquire() 原子操作，不存在并发安全问题
     *
     * 参数含义：
     *   RateType.OVERALL：全局限流（所有用户共享同一限流器）
     *   200：每秒 200 个令牌
     *   1：令牌容量为 1（滑动窗口大小）
     *   SECONDS：时间单位
     * </pre>
     *
     * <p><b>⚠️ Lua 脚本为什么必须是原子的？</b></p>
     * <pre>
     * 如果把"SISMEMBER 判重"、"GET 读库存"、"DECR 扣库存"、"SADD 标记已购"
     * 分开四次 Redis 命令执行，在高并发下会出现：
     *
     * 时刻 T1：用户A SISMEMBER → 未参与 ✅
     * 时刻 T2：用户A GET stock → 剩余 1 个 ✅
     * 时刻 T3：用户B SISMEMBER → 未参与 ✅（用户A 还没 SADD）
     * 时刻 T4：用户B GET stock → 剩余 1 个 ✅（用户A 还没 DECR）
     * 时刻 T5：用户A DECR → stock=0
     * 时刻 T6：用户B DECR → stock=-1 ❌ 超卖！
     *
     * Lua 脚本在 Redis 中是原子执行的（一条脚本内所有命令连续执行，不被打断），
     * 保证上述问题不会发生。
     * </pre>
     *
     * <p><b>⚠️ 金额处理：</b></p>
     * <pre>
     * seckillPrice 从活动 entity 中读取，是 BigDecimal 类型。
     * 发送到 MQ 的消息体（SeckillOrderMessage）中也用 BigDecimal，
     * 保证金额精度不丢失。
     *
     * ⚠️ 不要用 double 传金额！double 有精度问题。
     * </pre>
     */
    @Override
    public SeckillGrabVO grab(Long activityId) {
        // ⚠️ 步骤1：Redisson 限流（全局限流，200 QPS/秒）
        // ⚠️ trySetRate() 保证限流器只创建一次，重复调用不重置（幂等）
        RRateLimiter rateLimiter = redissonClient.getRateLimiter(
                RedisKey.RATE_LIMIT_PREFIX + activityId);
        try {
            rateLimiter.trySetRate(RateType.OVERALL, 200, 1, RateIntervalUnit.SECONDS);
        } catch (Exception e) {
            log.warn("[秒杀限流] 限流器初始化异常 activityId={}", activityId, e);
        }
        // ⚠️ tryAcquire(1)：尝试获取 1 个令牌，阻塞等待（非阻塞模式）
        // 返回 false 表示令牌不足（超过限流），直接返回系统繁忙
        boolean acquired = rateLimiter.tryAcquire(1);
        if (!acquired) {
            log.warn("[秒杀限流] 限流拦截 activityId={}", activityId);
            return SeckillGrabVO.fail("系统繁忙，请稍后再试");
        }

        // ⚠️ 步骤2：查活动，校验 status=1 且在有效期内
        SeckillActivity activity = activityMapper.selectById(activityId);
        if (activity == null) {
            return SeckillGrabVO.fail("活动不存在");
        }
        if (activity.getStatus() != 1) {
            return SeckillGrabVO.fail("活动未开始或已结束");
        }
        LocalDateTime now = LocalDateTime.now();
        if (now.isBefore(activity.getStartTime()) || now.isAfter(activity.getEndTime())) {
            return SeckillGrabVO.fail("活动未在进行中");
        }

        // ⚠️ 步骤3：获取当前用户 ID（从 ThreadLocal 读取，防止越权）
        Long userId = UserContext.get();
        if (userId == null) {
            return SeckillGrabVO.fail("请先登录");
        }

        // ⚠️ 步骤4：Lua 原子脚本（三合一：判重 + 扣库存 + 标记已购）
        // KEYS[1] = seckill:stock:{activityId}  → 库存 key
        // KEYS[2] = seckill:user:{activityId}   → 已购用户 Set key
        // ARGV[1] = userId.toString()           → 当前用户 ID
        String luaScript =
                "local stock = redis.call('GET', KEYS[1]) " +
                "if stock == false or tonumber(stock) <= 0 then " +
                "    return -1 " +               // -1: 库存不足
                "end " +
                "if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then " +
                "    return 0 " +                // 0: 已参与过
                "end " +
                "redis.call('DECR', KEYS[1]) " +
                "redis.call('SADD', KEYS[2], ARGV[1]) " +
                "return 1";                     // 1: 抢购成功

        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(luaScript);
        script.setResultType(Long.class);

        // ⚠️ Lua 脚本需要两个 Redis Key：stock key 和 user Set key
        List<String> luaKeys = new ArrayList<>();
        luaKeys.add(RedisKey.SECKILL_STOCK_PREFIX + activityId);
        luaKeys.add(RedisKey.SECKILL_USER_PREFIX + activityId);

        Long result = stringRedisTemplate.execute(
                script, luaKeys, userId.toString());

        // ⚠️ 步骤5：根据 Lua 结果返回不同响应
        if (result == null || result == -1) {
            // 库存不足
            return SeckillGrabVO.fail("库存不足");
        }
        if (result == 0) {
            // 已参与过
            return SeckillGrabVO.fail("您已经参与过本次秒杀");
        }
        if (result == 1) {
            // ⚠️ 抢购成功：发 MQ 消息，由 Consumer 异步建单
            // ⚠️ 注意：不能在 Lua 脚本里写 DB，只能操作 Redis
            //    正式建单（插 orders/order_item）必须异步执行
            SeckillOrderMessage message = new SeckillOrderMessage(
                    activityId, userId, activity.getSkuId(), activity.getSeckillPrice());
            seckillOrderProducer.sendSeckillOrderMessage(message);
            log.info("[秒杀抢购] 抢购成功 activityId={}, userId={}, skuId={}",
                    activityId, userId, activity.getSkuId());
            return SeckillGrabVO.success();
        }

        // 异常情况（理论上不会走到这里）
        return SeckillGrabVO.fail("系统繁忙，请稍后再试");
    }

    // ==================== 9. 用户端：我的秒杀订单 ====================

    /**
     * 查询当前用户的秒杀订单列表
     *
     * <p><b>💡 数据来源：</b></p>
     * <pre>
     * 直接查 seckill_order 表，不需要 JOIN orders 表。
     * 因为 seckill_order 本身已经存储了：
     *   - activity_id：所属活动
     *   - user_id：抢购用户
     *   - sku_id：秒杀的 SKU
     *   - seckill_price：秒杀价快照
     *   - order_id：关联的正式订单（NULL=建单中/失败）
     *   - status：状态（0=待创建 1=已创建 2=已取消）
     *
     * 需要额外查询的字段（从其他表 JOIN）：
     *   - orderNo：来自 orders 表（通过 order_id 关联）
     *   - createTime：来自 orders 表
     *   - expireTime：来自 orders 表
     *   - spuName/spuImage：来自 spu 表（通过 skuId → spuId）
     * </pre>
     *
     * <p><b>⚠️ 为什么用 UserContext.get() 而不是方法参数？</b></p>
     * <pre>
     * UserContext 是 ThreadLocal，存储当前请求线程的用户 ID。
     * 秒杀订单属于当前登录用户，不需要从接口参数传入 userId（防止越权）。
     *
     * 正确做法：
     *   Long userId = UserContext.get();
     *   if (userId == null) throw new BizException("请先登录");
     *
     * 错误做法：
     *   List<SeckillOrder> list = mapper.listByUserId(request.getUserId());
     *   → 用户 A 可以传用户 B 的 ID 查别人的订单 ❌
     * </pre>
     */
    @Override
    public List<SeckillOrderVO> myOrders() {
        // ⚠️ 步骤1：从 ThreadLocal 获取当前用户 ID（防越权）
        Long userId = UserContext.get();
        if (userId == null) {
            throw new BizException("请先登录");
        }

        // ⚠️ 步骤2：查 seckill_order 表（按 created_at 降序，最新的在前）
        List<SeckillOrder> orders = seckillOrderMapper.listByUserId(userId);
        if (orders == null || orders.isEmpty()) {
            return Collections.emptyList();
        }

        // ⚠️ 步骤3：批量查 orders 表拿 orderNo/createTime/expireTime
        Map<Long, Order> orderMap = new java.util.HashMap<>();
        for (SeckillOrder so : orders) {
            if (so.getOrderId() != null) {
                Order order = orderMapper.selectById(so.getOrderId());
                if (order != null) {
                    orderMap.put(so.getOrderId(), order);
                }
            }
        }

        // ⚠️ 步骤4：批量查 SPU（通过 skuId → Sku → spuId → SPU）
        // 收集所有唯一的 skuId，然后批量查 Sku 表，再批量查 SPU 表
        List<Long> skuIds = orders.stream()
                .map(SeckillOrder::getSkuId)
                .distinct()
                .collect(Collectors.toList());
        Map<Long, Sku> skuMap = skuMapper.selectBatchIds(skuIds).stream()
                .collect(Collectors.toMap(Sku::getId, s -> s, (a, b) -> a));

        List<Long> spuIds = skuMap.values().stream()
                .map(Sku::getSpuId)
                .distinct()
                .collect(Collectors.toList());
        Map<Long, Spu> spuMap = spuMapper.selectBatchIds(spuIds).stream()
                .collect(Collectors.toMap(Spu::getId, s -> s, (a, b) -> a));

        // ⚠️ 步骤5：组装 VO
        List<SeckillOrderVO> result = new ArrayList<>();
        for (SeckillOrder so : orders) {
            SeckillOrderVO vo = new SeckillOrderVO();
            vo.setId(so.getId());
            vo.setActivityId(so.getActivityId());
            vo.setSkuId(so.getSkuId());
            vo.setSeckillPrice(so.getSeckillPrice());
            vo.setOrderId(so.getOrderId());
            vo.setStatus(so.getStatus());

            // 从 orders 表取 orderNo/createTime/expireTime
            Order order = orderMap.get(so.getOrderId());
            if (order != null) {
                vo.setOrderNo(order.getOrderNo());
                vo.setCreateTime(order.getCreatedAt());
                vo.setExpireTime(order.getExpireTime());
            }

            // 从 Spu 表取 spuName/spuImage 快照
            Sku sku = skuMap.get(so.getSkuId());
            if (sku != null) {
                Spu spu = spuMap.get(sku.getSpuId());
                if (spu != null) {
                    vo.setSpuName(spu.getName());
                    vo.setSpuImage(spu.getImage());
                }
            }
            result.add(vo);
        }
        return result;
    }

    // ==================== 10. 定时任务：活动结束清理 ====================

    /**
     * 秒杀活动结束清理（每分钟执行一次）
     *
     * <p><b>💡 为什么需要定时任务？</b></p>
     * <pre>
     * 活动到期后，理论上应该自动停止抢购。
     * 但抢购接口（grab()）每次都要查 DB 判断 endTime，有性能开销。
     * 更可靠的方案是：到期后立即清理 Redis 数据 + 更新 DB 状态。
     *
     * 定时任务的作用：
     *   1. 每分钟扫描一次 end_time <= now AND status = 1 的活动
     *   2. 对每个到期活动：
     *      a. Redis SET seckill:stock:{id} 0  （库存清零，后续抢购立即返回"库存不足"）
     *      b. Redis DEL seckill:user:{id}      （清除已购用户集合，释放内存）
     *      c. DB UPDATE status = 2             （改为已结束状态）
     *
     * ⚠️ 为什么不用监听 endTime 事件？
     *   Redis 不支持定时事件，只能用轮询（定时任务）方式检查。
     *   每分钟检查一次足够及时，且不会对数据库造成太大压力（低频操作）。
     * </pre>
     *
     * <p><b>⚠️ 易错点（幂等性）：</b></p>
     * <pre>
     * 定时任务每分钟执行一次，可能多次命中同一个活动。
     * 由于条件 "status = 1" 的存在，第二次执行时：
     *   - end_time <= NOW() 仍然满足
     *   - 但 status 已被改为 2，不再满足 status=1 条件
     *   → 影响行数=0，不会重复清理 ✅
     *
     * 所以定时任务是幂等的，重复执行不会出错。
     * </pre>
     */
    @Scheduled(cron = "0 0 * * * ?") // 每分钟执行一次（秒=0, 分=0, 时=任意, 日=任意, 月=任意, 周=任意）
    public void endCleanup() {
        log.info("[秒杀定时] 开始执行活动结束清理...");

        // ⚠️ 步骤1：查出所有 end_time <= now AND status = 1 的活动
        // 注意：这里用 MyBatis-Plus 的 selectList，不依赖 Mapper 自定义方法
        List<SeckillActivity> endedActivities = activityMapper.selectList(
                new LambdaQueryWrapper<SeckillActivity>()
                        .eq(SeckillActivity::getStatus, 1)
                        .le(SeckillActivity::getEndTime, LocalDateTime.now()));

        if (endedActivities == null || endedActivities.isEmpty()) {
            log.info("[秒杀定时] 无到期活动需要清理");
            return;
        }

        // ⚠️ 步骤2：对每个到期活动执行清理
        for (SeckillActivity activity : endedActivities) {
            Long activityId = activity.getId();
            try {
                // a. Redis SET seckill:stock:{id} 0（库存清零，后续抢购返回"库存不足"）
                stringRedisTemplate.opsForValue().set(
                        RedisKey.SECKILL_STOCK_PREFIX + activityId, "0");

                // b. Redis DEL seckill:user:{id}（清除已购用户集合，释放内存）
                stringRedisTemplate.delete(RedisKey.SECKILL_USER_PREFIX + activityId);

                // c. DB UPDATE status = 2（改为已结束，条件 status=1 保证幂等）
                int rows = activityMapper.updateStatus(activityId, 2);
                log.info("[秒杀定时] 活动已结束清理 activityId={} rows={}", activityId, rows);

                // d. 清理 activity JSON（可选，节省内存）
                stringRedisTemplate.delete(RedisKey.SECKILL_ACT_PREFIX + activityId);

            } catch (Exception e) {
                // ⚠️ 单个活动清理失败不影响其他活动，记录日志后继续
                log.error("[秒杀定时] 活动清理失败 activityId={}", activityId, e);
            }
        }

        log.info("[秒杀定时] 活动结束清理完成，共处理 {} 个活动", endedActivities.size());
    }
}
