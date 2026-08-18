package com.sujian.module.order.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 订单明细实体
 *
 * <p><b>对应数据库表：</b>order_item</p>
 *
 * <p><b>为什么需要订单快照？</b></p>
 * <pre>
 * 订单创建时，把当时商品信息（名称、图片、规格、价格）保存到 order_item 中。
 * 这样即使后续商品改名、改价、下架，历史订单仍然显示当时的商品信息。
 * </pre>
 */
@Data
@TableName("order_item")
public class OrderItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属订单 ID */
    private Long orderId;

    /** 商品 SKU ID */
    private Long skuId;

    /** 商品 SPU ID */
    private Long spuId;

    /** 商品名称快照 */
    private String name;

    /** 商品图片快照 */
    private String image;

    /** 规格快照（如：白色/M码） */
    private String spec;

    /** 下单时的单价（已应用会员折扣后的价格） */
    private BigDecimal price;

    /** 购买数量 */
    private Integer quantity;

    /** 小计 = price × quantity */
    private BigDecimal subtotal;

    private LocalDateTime createdAt;
}
