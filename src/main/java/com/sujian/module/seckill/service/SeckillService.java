package com.sujian.module.seckill.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sujian.module.seckill.dto.SeckillActivityVO;
import com.sujian.module.seckill.dto.SeckillCreateRequest;
import com.sujian.module.seckill.dto.SeckillGrabVO;
import com.sujian.module.seckill.dto.SeckillOrderVO;

import java.util.List;

/**
 * 秒杀服务接口（P3 核心模块）
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本接口定义了秒杀链路的完整业务方法，涵盖：
 *   1. 管理端：创建活动、预热、列表查询、状态修改、删除
 *   2. 用户端：抢购（限流+Lua原子扣库存）、活动列表/详情、我的秒杀订单
 *
 * 为什么是接口而不是直接写实现？
 *   1. 符合分层架构：Controller 依赖 Service 接口，不耦合具体实现
 *   2. 便于后续创建 SeckillServiceImpl（实现类），遵循"面向接口编程"原则
 *   3. 接口文档清晰，调用方只看方法签名就能理解能力边界
 *
 * ⚠️ P3 秒杀链路完整流程（供理解各方法职责）：
 *   管理端：
 *     POST /api/admin/seckill                    → createActivity()
 *     POST /api/admin/seckill/preheat/{id}       → preheat()
 *     GET  /api/admin/seckill/list               → adminList()
 *     PATCH /api/admin/seckill/{id}/status       → updateStatus()
 *     DELETE /api/admin/seckill/{id}             → deleteActivity()
 *
 *   用户端：
 *     GET  /api/seckill/list                     → listActive()
 *     GET  /api/seckill/{id}                     → getDetail()
 *     POST /api/seckill/grab?activityId={id}     → grab()        ← 核心！限流+Lua
 *     GET  /api/seckill/my-orders                → myOrders()    ← 我的秒杀订单
 *
 *   定时任务（在 SeckillSchedule 中实现，不在本接口）：
 *     @Scheduled(cron="0 0 * * * ?") endCleanup()
 * </pre>
 */
public interface SeckillService {

    // ==================== 管理端：创建活动 ====================

    /**
     * 创建秒杀活动（管理端接口）
     *
     * <p><b>💡 流程：</b></p>
     * <ol>
     *   <li>校验 spuId 对应的 SPU 是否存在</li>
     *   <li>校验 skuId 对应的 SKU 是否存在，且属于该 SPU</li>
     *   <li>校验 startTime < endTime（时间区间合法）</li>
     *   <li>创建 SeckillActivity 实体（availableStock=totalStock, status=0）</li>
     *   <li>插入数据库，返回活动 ID</li>
     * </ol>
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 1. 金额校验：seckillPrice 必须 < sku.price（秒杀价必须低于原价）
     *    否则"秒杀"变成"加价卖"，业务逻辑矛盾。
     *
     * 2. 时间校验：startTime 必须 > now（不能创建已过时的活动）
     *    但允许 startTime = endTime（单点秒杀，瞬间完成）
     *
     * 3. 库存校验：totalStock 必须 <= sku.stock（活动库存不能超过商品实际库存）
     *    防止创建"卖不出去的活动"——用户抢到了但商品没货。
     * </pre>
     *
     * @param request 创建活动请求体
     * @return 创建成功返回活动实体（含自动回填的 id）
     */
    SeckillActivityVO createActivity(SeckillCreateRequest request);

    // ==================== 管理端：预热 ====================

    /**
     * 预热秒杀活动（管理端接口）
     *
     * <p><b>💡 预热的作用：</b></p>
     * <pre>
     * 预热是秒杀活动"启动"的开关。创建活动后 status=0（未开始），
     * 用户无法抢购。调用预热接口后：
     *   1. 将 availableStock 写入 Redis（seckill:stock:{id}）
     *   2. 将活动信息写入 Redis（seckill:activity:{id}，供抢购时快速校验）
     *   3. DB 中 status 从 0→1（进行中），用户才可以抢购
     *
     * 为什么不在 createActivity 时直接预热？
     *   因为管理端可能在活动开始前很久就创建好活动，预热是"激活"动作，
     *   与"创建"解耦，方便管理员控制活动上线时机。
     * </pre>
     *
     * <p><b>⚠️ 易错点（乐观锁）：</b></p>
     * <pre>
     * 必须用 "AND status = 0" 条件更新，防止重复预热：
     *   UPDATE seckill_activity SET status = 1 WHERE id = ? AND status = 0
     *
     * 不加条件的 UPDATE：
     *   两次并发调用都成功 → Redis stock 被覆盖写两次 → available_stock 重置为 totalStock ❌
     *
     * 加条件的 UPDATE：
     *   第一次：status=0 满足 → 更新成功（影响行数=1）✅
     *   第二次：status 已改为 1 → 条件不满足 → 更新失败（影响行数=0）✅
     *
     * 这就是"乐观锁"的思想：假设不会冲突，通过条件判断来防止并发问题。
     * </pre>
     *
     * <p><b>流程：</b></p>
     * <ol>
     *   <li>查活动，校验 status=0（只有未开始的活动才允许预热）</li>
     *   <li>Redis SET seckill:stock:{id} = availableStock（初始库存）</li>
     *   <li>Redis SET seckill:activity:{id} = 活动JSON（供抢购时快速读取）</li>
     *   <li>DB UPDATE status=1 WHERE id=? AND status=0（乐观锁防重复预热）</li>
     *   <li>影响行数=0 → 抛出"活动状态异常"</li>
     * </ol>
     *
     * @param activityId 活动 ID
     */
    void preheat(Long activityId);

    // ==================== 管理端：列表查询 ====================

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
     * <p><b>参数说明：</b></p>
     * <ul>
     *   <li>page：第几页（从 1 开始）</li>
     *   <li>size：每页条数</li>
     *   <li>status：筛选条件，null=全部，0=未开始，1=进行中，2=已结束</li>
     * </ul>
     *
     * @param page   页码（从 1 开始）
     * @param size   每页条数
     * @param status 活动状态筛选（可 null）
     * @return 分页结果（含 total 和 records 列表）
     */
    IPage<SeckillActivityVO> adminList(int page, int size, Integer status);

    // ==================== 管理端：修改状态 ====================

    /**
     * 管理员手动修改活动状态
     *
     * <p><b>💡 使用场景：</b></p>
     * <pre>
     * 场景1：活动进行中，但发现异常（如价格设置错误），管理员手动下架：
     *   UPDATE status = 2 WHERE id = ?
     *
     * 场景2：活动未开始，管理员想提前结束（比如商品突然缺货）：
     *   UPDATE status = 2 WHERE id = ?
     *
     * 场景3：活动已结束，但 Redis 数据未清理，管理员手动重置：
     *   UPDATE status = 0 WHERE id = ?（同时清理 Redis）
     *
     * ⚠️ 注意：此操作是管理员特权操作，不做乐观锁（低频场景）。
     * </pre>
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 如果活动正在进行中（status=1），手动改为 status=0 或 status=2 时，
     * 必须同步清理 Redis（删除 seckill:stock:{id} 和 seckill:user:{id}），
     * 否则用户仍可能通过 Redis 中的旧数据进行抢购。
     *
     * 清理顺序：先清 Redis，再更新 DB（防止并发窗口期数据不一致）。
     * </pre>
     *
     * @param activityId 活动 ID
     * @param status     目标状态（0=未开始，1=进行中，2=已结束）
     */
    void updateStatus(Long activityId, Integer status);

    // ==================== 管理端：删除活动 ====================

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
     *
     * @param activityId 活动 ID
     */
    void deleteActivity(Long activityId);

    // ==================== 用户端：活动列表 ====================

    /**
     * 查询进行中（status=1）的秒杀活动列表
     *
     * <p><b>💡 为什么只返回 status=1 的活动？</b></p>
     * <pre>
     * 前端秒杀列表页只需要展示"可抢"的活动：
     *   - status=0（未开始）：用户看不到，避免提前泄露活动信息
     *   - status=2（已结束）：库存已清空，无展示价值
     *
     * 定时任务会在 end_time 到达后自动将 status 从 1→2，
     * 所以正常情况下不会遗漏"刚好结束"的活动。
     * </pre>
     *
     * <p><b>💡 为什么不直接用 DB available_stock 展示剩余库存？</b></p>
     * <pre>
     * ⚠️ 这是一个常见坑！
     *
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
     *
     * <p><b>流程：</b></p>
     * <ol>
     *   <li>查询 DB 中 status=1 的活动列表（按 start_time 升序）</li>
     *   <li>遍历每个活动：查 SPU 拿 spuName/spuImage</li>
     *   <li>从 Redis 读取实时库存，覆盖 availableStock（如果 Redis 有值）</li>
     *   <li>组装 SeckillActivityVO 列表返回</li>
     * </ol>
     *
     * @return 进行中活动列表（含 SPU 信息和 Redis 实时库存）
     */
    List<SeckillActivityVO> listActive();

    // ==================== 用户端：活动详情 ====================

    /**
     * 查询单个秒杀活动详情
     *
     * <p><b>💡 与 listActive() 的区别：</b></p>
     * <pre>
     * listActive()：批量查询，只返回 status=1 的活动，含 SPU 信息和 Redis 库存
     * getDetail()：单个查询，可查任意 status 的活动（管理端也可能用）
     *
     * 本方法主要用于：
     *   1. 用户点击活动卡片后，进入详情页
     *   2. 管理端查看活动配置详情
     *   3. 预热前的预检（检查活动是否存在、时间是否合法）
     * </pre>
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 如果 activityId 不存在 → 抛出 BizException("活动不存在")
     * 不要返回 null！null 会让前端出现 NullPointerException，
     * 而 BizException 会被 GlobalExceptionHandler 统一处理，返回友好的错误响应。
     * </pre>
     *
     * @param activityId 活动 ID
     * @return 活动详情 VO（含 SPU 信息 + Redis 实时库存）
     */
    SeckillActivityVO getDetail(Long activityId);

    // ==================== 用户端：抢购（核心！） ====================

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
     *
     * <p><b>参数：</b></p>
     * <ul>
     *   <li>activityId：秒杀活动 ID</li>
     * </ul>
     *
     * <p><b>返回：</b></p>
     * <ul>
     *   <li>success=true：抢购成功，异步建单中（稍后可查我的秒杀订单）</li>
     *   <li>success=false：失败原因在 message 字段中</li>
     * </ul>
     */
    SeckillGrabVO grab(Long activityId);

    // ==================== 用户端：我的秒杀订单 ====================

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
     *   - spuName/spuImage：来自 spu 表（通过 sku_id → spu_id）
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
     *
     * <p><b>流程：</b></p>
     * <ol>
     *   <li>从 UserContext 获取当前用户 ID</li>
     *   <li>查 seckill_order 表，按 created_at 降序排列</li>
     *   <li>遍历结果：对每条记录，查 orders 表取 orderNo/createTime/expireTime</li>
     *   <li>查 spu 表取 spuName/spuImage（通过 skuId → spuId）</li>
     *   <li>组装 SeckillOrderVO 列表返回</li>
     * </ol>
     *
     * @return 当前用户的秒杀订单列表
     */
    List<SeckillOrderVO> myOrders();
}
