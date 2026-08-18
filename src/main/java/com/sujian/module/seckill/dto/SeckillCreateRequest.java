package com.sujian.module.seckill.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 秒杀活动创建请求 DTO
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本 DTO 对应管理端创建秒杀活动的接口：
 *   POST /api/admin/seckill
 *   Body: { spuId, skuId, activityName, seckillPrice, totalStock, startTime, endTime }
 *
 * 为什么单独建 DTO 而不是直接用 SeckillActivity 实体？
 *   1. 职责分离：Entity 对应数据库表，DTO 对应接口入参，两者职责不同
 *   2. 校验前置：DTO 上加 @NotNull/@NotBlank/@Min 等校验注解，
 *      Controller 用 @Valid 触发，非法请求在 Service 层之前就被拦截
 *   3. 安全性：避免前端直接传 status、id、createdAt 等服务端控制的字段
 * </pre>
 *
 * <p><b>⚠️ 常见坑预警：</b></p>
 * <pre>
 * ⚠️ 秒杀价必须小于原价（业务校验，不在 DTO 里做，在 Service 层校验）
 * ⚠️ startTime 必须早于 endTime（同上，Service 层校验）
 * ⚠️ totalStock 必须 > 0（DTO 层用 @Min(1) 兜底）
 * </pre>
 */
@Data
public class SeckillCreateRequest {

    /**
     * 所属 SPU 的 ID
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 这里传的是 spuId，不是 spu 对象！
     * 前端只知道 SPU 的 ID，不知道名称/图片等信息。
     * Service 层会根据 spuId 查出 SPU 信息，校验其是否存在、是否上架。
     *
     * 如果传入的 spuId 不存在 → BizException("商品不存在")
     * </pre>
     */
    @NotNull(message = "spuId不能为空")
    private Long spuId;

    /**
     * 参与秒杀的 SKU ID
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 一场秒杀活动只针对一个 SKU（一个具体规格）限量抢购。
     * 例如：同一款手机（SPU），只有"256GB 黑色"这个 SKU 参与秒杀。
     *
     * Service 层需要校验：
     *   1. skuId 对应的 SKU 是否存在
     *   2. 该 SKU 是否属于传入的 spuId（防止跨 SPU 绑定）
     *   3. 该 SKU 的库存是否充足（>= totalStock）
     * </pre>
     */
    @NotNull(message = "skuId不能为空")
    private Long skuId;

    /**
     * 活动名称
     *
     * <p><b>💡 命名规范：</b></p>
     * <pre>
     * 建议格式："{商品名}限时秒杀" 或 "{节日}{商品名}特惠"
     * 示例："iPhone 15 限时秒杀"、"618 手机秒杀专场"
     *
     * 这个名称会展示在秒杀列表页和订单记录中，要简洁且有吸引力。
     * </pre>
     */
    @NotBlank(message = "活动名称不能为空")
    private String activityName;

    /**
     * 秒杀价格
     *
     * <p><b>⚠️ 易错点（金额精度）：</b></p>
     * <pre>
     * ⚠️ 绝对不能用 double！
     * double 是二进制浮点数，存在精度问题：
     *   0.1 + 0.2 = 0.30000000000000004  ❌
     *
     * 前端传来的是 JSON 数字，Jackson 反序列化时会自动转成 BigDecimal。
     * 但如果前端传的是字符串 "99.99"，则需要在 Service 层用 new BigDecimal(String) 转换。
     *
     * 业务规则：seckillPrice 必须 < 原 SKU 的 price（否则就不是秒杀了）
     * </pre>
     */
    @NotNull(message = "秒杀价格不能为空")
    private BigDecimal seckillPrice;

    /**
     * 活动总库存（本场秒杀最多可卖出的数量）
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * ⚠️ totalStock 必须 > 0，否则预热后 Redis 里库存为 0，用户永远抢不到
     *
     * ⚠️ totalStock 不能超过对应 SKU 的可用库存（库存冗余校验）
     *   - 如果 SKU 库存不足，活动创建应该失败
     *   - 防止出现"活动有库存但商品实际没货"的尴尬局面
     *
     * ⚠️ 字段类型用 Integer 而非 Long：
     *   - 秒杀场景下，单场活动库存通常不会超过 int 最大值（21亿）
     *   - 用 Integer 节省存储空间，Redis SET 和 DB INT 都够用
     * </pre>
     */
    @NotNull(message = "总库存不能为空")
    @Min(value = 1, message = "总库存必须大于0")
    private Integer totalStock;

    /**
     * 活动开始时间
     *
     * <p><b>⚠️ 易错点（时间校验）：</b></p>
     * <pre>
     * ⚠️ startTime 必须 > now（不能是过去的时间）
     *   - 如果 startTime 已经是过去时间，活动创建后用户立刻就能抢，
     *     但这不符合"定时秒杀"的业务预期
     *   - 正确做法：创建时 status=0（未开始），到 startTime 时自动或手动预热
     *
     * ⚠️ startTime 必须 < endTime（时间区间合法）
     *   - 这是 Service 层的业务校验，DTO 层面无法表达
     * </pre>
     */
    @NotNull(message = "开始时间不能为空")
    private LocalDateTime startTime;

    /**
     * 活动结束时间
     *
     * <p><b>💡 定时任务依赖此字段：</b></p>
     * <pre>
     * @Scheduled(cron="0 0 * * * ?") 每分钟扫描：
     *   SELECT * FROM seckill_activity
     *   WHERE end_time &lt;= NOW() AND status = 1
     *
     * 找到所有已到期但状态仍为"进行中"的活动，执行清理操作。
     * 所以 endTime 必须准确设置，否则活动会持续"进行中"状态。
     * </pre>
     */
    @NotNull(message = "结束时间不能为空")
    private LocalDateTime endTime;
}
