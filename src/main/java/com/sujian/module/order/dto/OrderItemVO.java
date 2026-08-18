package com.sujian.module.order.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 订单明细 VO（返回给前端）
 *
 * <p><b>字段对齐说明（与前端 types.ts 的 OrderItem 一致）：</b></p>
 * <pre>
 * 前端 OrderItem 定义：
 *   { id, orderId, skuId, spuId, name, image, spec, price, quantity, subtotal }
 * </pre>
 *
 * <p><b>为什么叫"快照"？</b></p>
 * 订单创建时把商品信息（名称/图片/规格/价格）复制一份到订单明细中。
 * 即使后续商品改名、改价、下架，历史订单依然显示下单时的信息。
 * 这是电商系统的标准做法（防止"订单跟着商品变"）。
 */
@Data
public class OrderItemVO {

    /** 明细 ID */
    private Long id;

    /** 所属订单 ID */
    private Long orderId;

    /** SKU ID */
    private Long skuId;

    /** SPU ID */
    private Long spuId;

    /** 商品名称快照 */
    private String name;

    /** 商品图片快照 */
    private String image;

    /** 规格快照 */
    private String spec;

    /** 下单时单价（已应用会员折扣） */
    private BigDecimal price;

    /** 购买数量 */
    private Integer quantity;

    /** 小计 = price × quantity */
    private BigDecimal subtotal;
}
