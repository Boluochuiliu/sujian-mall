package com.sujian.module.order.dto;

import lombok.Data;

/**
 * 订单创建请求 DTO
 *
 * <p><b>为什么订单创建不需要传商品列表？</b></p>
 * <pre>
 * 商品从 Redis 购物车（cart:{userId}）中读取。
 * 前端先加购物车 → 结算页勾选 → 提交订单时只传优惠券/积分参数。
 *
 * 这样设计的好处：
 *   1. 商品数据来源唯一（购物车），不会出现前后端数据不一致
 *   2. 下单原子性：购物车快照 → 订单 → 清购物车，一个事务搞定
 *   3. 前端提交更简单：不用回传大段商品 JSON
 * </pre>
 *
 * <p><b>couponId / pointsDeduct 为什么可空？</b></p>
 * <ul>
 *   <li>couponId：不使用优惠券时传 null（优惠券模块 P4 实现）</li>
 *   <li>pointsDeduct：不使用积分时传 null 或 0（积分模块 P5 实现）</li>
 * </ul>
 *
 * <p><b>与前端 CreateOrderRequest 的字段对齐：</b></p>
 * <pre>
 * 前端定义：{ couponId?, pointsDeduct?, addressId?, items? }
 * 后端接收：couponId / pointsDeduct（items 可选，供"立即购买"直购场景）
 * </pre>
 */
@Data
public class OrderCreateRequest {

    /** 优惠券 ID（可选，不用券时为 null） */
    private Long couponId;

    /** 抵扣积分数量（可选，不用积分为 0） */
    private Integer pointsDeduct;

    /** 收货地址 ID（P2 暂未实现地址模块，预留字段） */
    private Long addressId;

    /**
     * 直接购买商品列表（可选）
     * 场景：商品详情页点"立即购买"时传 [{skuId, quantity}]，
     *       不走购物车，直接生成订单。
     */
    private java.util.List<DirectBuyItem> items;

    /**
     * 立即购买条目（内部类）
     */
    @Data
    public static class DirectBuyItem {
        private Long skuId;
        private Integer quantity;
    }
}
