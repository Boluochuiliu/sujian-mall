package com.sujian.module.seckill.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 秒杀活动响应 VO（返回给前端）
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 这个 VO 是秒杀活动列表/详情接口的统一返回结构。
 *
 * 它同时包含两部分信息：
 *   1. 秒杀活动自身字段（来自 seckill_activity 表）
 *   2. SPU 展示字段（spuName / spuImage，来自 spu 表，查询时 JOIN 或单独查出）
 *
 * 为什么不在 entity 里直接加 spuName/spuImage？
 *   - entity 保持纯净，只对应数据库表字段（第三范式）
 *   - VO 是面向前端契约的，可以把多表数据拼装在一起
 *   - 符合"查询时组装，存储时分离"的分层设计原则
 * </pre>
 *
 * <p><b>⚠️ 前端契约（必须严格遵循）：</b></p>
 * <pre>
 * 以下字段名大小写必须与前端 TypeScript 类型定义完全一致：
 *   id, spuId, skuId, activityName, seckillPrice,
 *   totalStock, availableStock, startTime, endTime, status,
 *   spuName, spuImage
 *
 * 缺少任何一个字段都会导致前端 TS 编译错误或运行时 undefined。
 * </pre>
 */
@Data
public class SeckillActivityVO {

    /**
     * 秒杀活动 ID
     *
     * <p><b>💡 为什么需要这个字段？</b></p>
     * 前端需要用这个 ID 发起抢购请求（POST /api/seckill/grab?activityId={id}）。
     * 注意：不是 spuId，而是这场秒杀活动自己的主键。
     */
    private Long id;

    /**
     * 所属 SPU 的 ID
     *
     * <p><b>💡 为什么返回 spuId 而不是直接返回 SPU 对象？</b></p>
     * 避免嵌套过深，前端拿到 spuId 后可以按需发起单独的商品查询。
     * 但在秒杀列表中，我们通常会一次性把 spuName/spuImage 拼进来，减少请求次数。
     */
    private Long spuId;

    /**
     * 参与秒杀的 SKU ID
     *
     * <p><b>💡 为什么只返回一个 skuId？</b></p>
     * 一场秒杀活动只针对一个 SKU（一个规格）限量抢购。
     * 前端用这个 ID 下单时，知道要抢的是哪个具体规格。
     */
    private Long skuId;

    /**
     * 活动名称
     *
     * <p><b>示例：</b>"618手机秒杀"、"双11限时特惠"</p>
     */
    private String activityName;

    /**
     * 秒杀价格
     *
     * <p><b>⚠️ 金额必须用 BigDecimal，绝对不能用 double/float！</b></p>
     * <pre>
     * double 是二进制浮点数，存在精度问题：
     *   0.1 + 0.2 = 0.30000000000000004  ❌
     *
     * BigDecimal 是精确小数，适合金融计算：
     *   new BigDecimal("99.99").compareTo(new BigDecimal("99.99")) == 0  ✅
     *
     * 序列化时注意：Jackson 默认会把 BigDecimal 序列化为数字（不是字符串），
     * 前端收到的就是标准 JSON 数字，如 99.99。
     * </pre>
     */
    private BigDecimal seckillPrice;

    /**
     * 活动总库存（创建时写入，全程不可变）
     *
     * <p><b>💡 用途：</b></p>
     * <pre>
     * 1. 前端展示"已售出 X / 总共 Y"进度条
     * 2. 计算剩余比例 = availableStock / totalStock
     * 3. 与 Redis 中的库存对比，判断 Redis 是否异常
     * </pre>
     */
    private Integer totalStock;

    /**
     * DB 中剩余的秒杀库存（兜底校验用）
     *
     * <p><b>⚠️ 重要：这个值可能与 Redis 中的实际库存不一致！</b></p>
     * <pre>
     * 正常情况（预热后）：
     *   Redis seckill:stock:{id} = available_stock（初始相同）
     *   抢购时：只更新 Redis（DECR），不更新 DB
     *
     * 所以查询接口返回的 availableStock 是 DB 中的值，
     * 真正判断能否抢购要看 Redis。
     *
     * 但前端展示的"剩余库存"可以取两者中较小的那个作为兜底：
     *   displayStock = Math.min(redisStock, dbAvailableStock)
     * </pre>
     */
    private Integer availableStock;

    /**
     * 活动开始时间
     *
     * <p><b>⚠️ 前端展示格式：</b></p>
     * <pre>
     * Jackson 默认序列化 LocalDateTime 为 ISO-8601 格式字符串：
     *   "2025-11-11T00:00:00"
     *
     * 如果前端需要其他格式（如 "2025-11-11 00:00:00"），
     * 需要在 VO 字段上加 @JsonFormat 注解：
     *   @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
     *   private LocalDateTime startTime;
     *
     * 当前版本先使用默认格式，后续根据前端需求调整。
     * </pre>
     */
    private LocalDateTime startTime;

    /**
     * 活动结束时间
     *
     * <p><b>💡 定时任务如何用到这个字段？</b></p>
     * <pre>
     * @Scheduled(cron="0 0 * * * ?") 每分钟扫描一次：
     *   SELECT * FROM seckill_activity
     *   WHERE end_time &lt;= NOW() AND status = 1
     *
     * 找到所有已到期的活动，执行清理（Redis 清零 + DB 状态改 2）。
     * </pre>
     */
    private LocalDateTime endTime;

    /**
     * 活动状态
     * <ul>
     *   <li>0 = 未开始（已创建但尚未预热）</li>
     *   <li>1 = 进行中（已预热，可接受抢购）</li>
     *   <li>2 = 已结束（定时任务清理，或管理员手动关闭）</li>
     * </ul>
     *
     * <p><b>⚠️ 前端状态映射：</b></p>
     * <pre>
     * 0 → "未开始"（灰色按钮，不可点击）
     * 1 → "抢购中"（高亮按钮，可点击）
     * 2 → "已结束"（灰色按钮，显示"已售罄"或"活动结束"）
     * </pre>
     */
    private Integer status;

    /**
     * SPU 商品名称（来自 spu 表，查询时拼装）
     *
     * <p><b>💡 为什么实体里没有这个字段？</b></p>
     * <pre>
     * seckill_activity 表只存 spu_id（外键），不存 spu_name。
     * 这是数据库第三范式的体现——避免数据冗余和不一致。
     *
     * 但在 VO 层面，为了方便前端展示，我们在 Service 层
     * 根据 spuId 查出 spuName 并拼入 VO。
     *
     * 类比：order_item 表里也只存 spu_id，查询订单详情时再查 spu.name。
     * </pre>
     */
    private String spuName;

    /**
     * SPU 商品主图 URL（来自 spu 表，查询时拼装）
     *
     * <p><b>💡 与 spuName 同理：</b></p>
     * <pre>
     * seckill_activity 表只存 sku_id，但前端需要展示商品图片。
     * 图片 URL 从 spu 表取（因为同一 SPU 下的所有 SKU 共享同一张主图）。
     *
     * 如果业务上需要展示 SKU 级别的规格图，
     * 则额外从 sku 表取 image 字段，这里暂不处理。
     * </pre>
     */
    private String spuImage;
}
