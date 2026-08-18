package com.sujian.module.seckill.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 秒杀订单 VO（返回给前端，用于"我的秒杀订单"列表接口）
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本 VO 对应用户查询接口 GET /api/seckill/my-orders 的返回结构。
 *
 * 与 seckill_order 实体不同，VO 需要把"多表信息拼装"后返回给前端：
 *   - seckill_order 表：记录抢购结果、关联正式订单 ID
 *   - orders 表（通过 orderId 关联）：获取订单号、创建时间、超时时间、状态
 *   - spu 表（通过 skuId → spuId）：获取商品名称、图片快照
 *
 * 为什么要在 VO 里拼装？
 *   - 前端"我的订单"页面需要一次性展示所有信息，避免多次请求
 *   - 符合 Controller 层返回 VO、不返回 Entity 的分层规范
 *   - spuName/spuImage 作为快照存入，即使商品后续改名/下架也不影响历史展示
 * </pre>
 *
 * <p><b>⚠️ 状态映射（前端必知）：</b></p>
 * <pre>
 * seckill_order.status:
 *   0 → 待创建（Consumer 正在处理，前端可展示"秒杀成功，正在为您创建订单…"）
 *   1 → 已创建（order_id 已回填，前端展示为普通订单，可进入支付流程）
 *   2 → 已取消（超时未支付 或 建单失败回滚，前端展示"已取消"）
 *
 * ⚠️ 注意：前端不应把 status=0 的订单直接展示为"待付款"，
 *   因为此时 orders 表可能还没有对应记录（Consumer 异步处理中）。
 *   建议 UI 上单独给 status=0 加一个 loading 态提示。
 * </pre>
 */
@Data
public class SeckillOrderVO {

    /**
     * 秒杀订单主键 ID（seckill_order.id）
     *
     * <p><b>💡 这个字段的作用：</b></p>
     * <pre>
     * 主要用于后端内部追踪，前端通常不需要直接使用。
     * 如果前端需要跳转到订单详情，使用的是 orderId（正式订单 ID），不是这个 id。
     * </pre>
     */
    private Long id;

    /**
     * 所属秒杀活动 ID
     *
     * <p><b>💡 用途：</b></p>
     * <pre>
     * 前端一般不需要展示这个字段，但后端查询时可能用它来关联活动信息。
     * 例如：判断该秒杀活动是否已结束（status=2），从而决定是否还能继续支付。
     * </pre>
     */
    private Long activityId;

    /**
     * 秒杀的 SKU ID（快照）
     *
     * <p><b>💡 为什么是快照？</b></p>
     * <pre>
     * 用户在秒杀时抢到的是某个特定 SKU（如 iPhone 15 黑色 128G）。
     * 即使该 SKU 后续被下架或改价，历史秒杀订单仍应保留当时的 SKU ID，
     * 方便后续查询和可能的售后处理。
     * </pre>
     */
    private Long skuId;

    /**
     * 秒杀价格（快照）
     *
     * <p><b>⚠️ 金额必须用 BigDecimal，绝对不能用 double！</b></p>
     * <pre>
     * 与 SeckillActivityVO.seckillPrice 同源，但这里存的是抢到时写入 DB 的值。
     * 若 Consumer 建单时 SKU 价格被修改，应以 seckill_order.seckill_price 为准，
     * 而不是实时查 SKU 表（保证订单金额的一致性）。
     * </pre>
     */
    private BigDecimal seckillPrice;

    /**
     * 关联的正式订单 ID
     *
     * <p><b>⚠️ 这个字段是异步回填的！</b></p>
     * <pre>
     * 用户抢购成功（Lua 返回 1）后，seckill_order.order_id 初始为 NULL（status=0）。
     * MQ Consumer 异步执行建单逻辑，完成后回填 order_id 并把 status 改为 1。
     *
     * 前端判断逻辑：
     *   order_id == null  → 订单还在创建中，展示 loading 态
     *   order_id != null  → 订单已创建，可以点击进入订单详情
     * </pre>
     */
    private Long orderId;

    /**
     * 秒杀订单状态
     * <ul>
     *   <li>0 = 待创建（Consumer 尚未建单）</li>
     *   <li>1 = 已创建（order_id 已回填，等价于普通订单状态）</li>
     *   <li>2 = 已取消（超时未支付 或 建单失败回滚）</li>
     * </ul>
     *
     * <p><b>⚠️ 前端状态文案映射：</b></p>
     * <pre>
     * 0 → "秒杀成功，创建中…"  （绿色，可点击跳转但不能支付）
     * 1 → "待付款"            （橙色，可点击支付）
     * 2 → "已取消"            （灰色，不可操作）
     * </pre>
     */
    private Integer status;

    /**
     * 正式订单号（来自 orders 表，Consumer 建单后回填）
     *
     * <p><b>⚠️ 与 orderId 的关系：</b></p>
     * <pre>
     * orderId      → Long，orders 表主键（数据库内关联用）
     * orderNo      → String，展示给用户看的订单编号（如 "SJ202511110000001"）
     *
     * 前端跳转订单详情用 orderId（查 orders 表），前端展示用 orderNo。
     * 两者在 status=1 时都有值，status=0/2 时 orderNo 为 null 或空串。
     * </pre>
     */
    private String orderNo;

    /**
     * 订单创建时间（来自 orders 表，Consumer 建单后回填）
     *
     * <p><b>💡 与 seckill_order.createdAt 的区别：</b></p>
     * <pre>
     * seckill_order.createdAt  → 抢购成功的时刻（Lua 脚本执行时间）
     * orders.create_time       → 正式订单创建的时刻（Consumer 建单时间）
     *
     * 两者通常相差几毫秒到几百毫秒（MQ 消费延迟），但对于"用户何时抢到"的展示，
     * 用 seckill_order 的创建时间更准确。
     * 这里返回 orders.create_time 是为了与前端其他"我的订单"接口保持一致。
     * </pre>
     */
    private LocalDateTime createTime;

    /**
     * 订单超时时间（create_time + 30分钟）
     *
     * <p><b>⚠️ 前端倒计时展示：</b></p>
     * <pre>
     * 当 status=1（待付款）时，前端需要用这个字段做倒计时展示：
     *   剩余时间 = expireTime - 当前时间
     *
     * 注意：
     *   - expireTime 是绝对时间，前端需要做差计算
     *   - 超过 expireTime 后，用户再点支付会收到"订单已失效"提示
     *   - 实际取消由 OrderTimeoutConsumer 异步执行，前端不要自己判断超时
     * </pre>
     */
    private LocalDateTime expireTime;

    /**
     * SPU 商品名称快照
     *
     * <p><b>💡 数据来源：</b></p>
     * <pre>
     * 查询时通过 skuId 关联 sku 表拿到 spuId，再关联 spu 表取 name。
     * 这是"展示型字段"，不参与任何业务逻辑，只用于前端渲染。
     *
     * ⚠️ 不要在这里返回完整 SPU 对象，避免响应体积过大。
     * </pre>
     */
    private String spuName;

    /**
     * SPU 商品主图 URL 快照
     *
     * <p><b>💡 与 spuName 同理：</b></p>
     * <pre>
     * 同一 SPU 下的所有 SKU 共享主图，所以从 spu 表取 image 即可。
     * 前端用这个 URL 展示商品缩略图（100×100 等小尺寸）。
     * </pre>
     */
    private String spuImage;
}
