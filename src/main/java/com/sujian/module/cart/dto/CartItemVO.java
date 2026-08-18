package com.sujian.module.cart.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 购物车条目 VO（返回给前端）
 *
 * <p><b>字段对齐说明（与前端 types.ts 的 CartItem 一致）：</b></p>
 * <pre>
 * 前端 CartItem 定义：
 *   { skuId, spuId, name, image, spec, price, quantity, selected }
 *
 * selected（是否勾选）是前端本地状态，后端不持久化，默认返回 true
 * （新加入购物车的商品默认勾选，符合电商习惯）。
 * </pre>
 *
 * <p><b>⚠️ 为什么购物车存原价（price）而不是会员折扣价？</b></p>
 * <pre>
 * 会员折扣率会随用户等级变化（REGULAR=1.0 / SILVER=0.95 / GOLD=0.90 / BLACK=0.85）。
 * 如果购物车存折扣价：
 *   用户等级升级后 → 购物车价格不会自动变 → 显示错误 ❌
 * 存原价：
 *   每次展示/下单时用"原价 × 当前折扣率"实时计算 → 永远正确 ✅
 *
 * 这就是"数据以 DB 为准、展示实时计算"的设计思想。
 * </pre>
 */
@Data
public class CartItemVO {

    /** SKU ID（Redis Hash 的 field） */
    private Long skuId;

    /** 所属 SPU ID（用于跳转商品详情页） */
    private Long spuId;

    /** 商品名称快照 */
    private String name;

    /** 商品图片 */
    private String image;

    /** 规格快照（如：黑色/青轴/有线版） */
    private String spec;

    /** 原价（下单时再根据会员等级计算折扣价） */
    private BigDecimal price;

    /** 数量 */
    private Integer quantity;

    /** 是否勾选（前端本地状态，后端默认 true） */
    private Boolean selected = true;
}
