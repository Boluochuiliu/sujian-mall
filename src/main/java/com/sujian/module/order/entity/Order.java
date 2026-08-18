package com.sujian.module.order.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 订单主表实体
 *
 * <p><b>对应数据库表：</b>orders</p>
 *
 * <p><b>订单状态流转：</b></p>
 * <pre>
 * 0(待付款) → 1(已付款) → 2(已发货) → 3(已完成)
 *                      ↓
 *                   4(已取消)
 * </pre>
 */
@Data
@TableName("orders")
public class Order {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 订单号（全局唯一，格式：SJ + yyyyMMddHHmmss + 4位随机数） */
    private String orderNo;

    /** 下单用户 ID */
    private Long userId;

    /** 商品原价总额（所有 SKU 的 price × quantity 之和） */
    private BigDecimal totalAmount;

    /** 会员折扣减免金额 */
    private BigDecimal discountAmount;

    /** 优惠券减免金额 */
    private BigDecimal couponAmount;

    /** 抵扣积分数量 */
    private Integer pointsDeduct;

    /** 积分抵现金额 */
    private BigDecimal pointsCost;

    /** 实付金额 = totalAmount - discountAmount - couponAmount - pointsCost */
    private BigDecimal payAmount;

    /**
     * 订单状态
     * <ul>
     *   <li>0 = 待付款（下单后未支付）</li>
     *   <li>1 = 已付款（用户已支付）</li>
     *   <li>2 = 已发货（管理员操作发货）</li>
     *   <li>3 = 已完成（用户确认收货）</li>
     *   <li>4 = 已取消（用户主动取消或超时未支付）</li>
     * </ul>
     */
    private Integer status;

    /** 订单超时时间（下单时写入 now+30min，超时未付自动取消） */
    private LocalDateTime expireTime;

    /** 支付时间 */
    private LocalDateTime paidAt;

    /** 取消原因 */
    private String cancelReason;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
