package com.sujian.module.order.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 订单响应 DTO（返回给前端）
 *
 * <p><b>字段对齐说明（与前端 types.ts 的 Order 一致）：</b></p>
 * <pre>
 * 前端 Order 定义：
 *   { id, orderNo, userId, totalAmount, discountAmount, couponAmount,
 *     pointsDeduct, pointsCost, payAmount, status, expireTime,
 *     paidAt, cancelReason, createdAt, items[] }
 * </pre>
 *
 * <p><b>金额字段含义：</b></p>
 * <pre>
 * totalAmount    = Σ(商品原价 × 数量)                 —— 商品原价总额
 * discountAmount = Σ((原价 - 会员折扣价) × 数量)       —— 会员折扣减免
 * couponAmount   = 优惠券减免金额（满减/折扣券计算得出）
 * pointsCost     = 积分抵现金额（pointsDeduct / 100）
 * payAmount      = totalAmount - discountAmount - couponAmount - pointsCost
 * </pre>
 */
@Data
public class OrderDTO {

    /** 订单 ID */
    private Long id;

    /** 订单号 */
    private String orderNo;

    /** 下单用户 ID */
    private Long userId;

    /** 商品原价总额 */
    private BigDecimal totalAmount;

    /** 会员折扣减免金额 */
    private BigDecimal discountAmount;

    /** 优惠券减免金额 */
    private BigDecimal couponAmount;

    /** 抵扣积分数量 */
    private Integer pointsDeduct;

    /** 积分抵现金额 */
    private BigDecimal pointsCost;

    /** 实付金额 */
    private BigDecimal payAmount;

    /** 订单状态：0待付款 1已付款 2已发货 3已完成 4已取消 */
    private Integer status;

    /** 订单超时时间 */
    private java.time.LocalDateTime expireTime;

    /** 支付时间 */
    private java.time.LocalDateTime paidAt;

    /** 取消原因 */
    private String cancelReason;

    /** 创建时间 */
    private java.time.LocalDateTime createdAt;

    /** 订单明细列表 */
    private List<OrderItemVO> items;
}
