package com.sujian.module.cart.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 加入购物车请求 DTO
 *
 * <p><b>为什么单独建 DTO 而不是直接用 Map？</b></p>
 * <pre>
 * 1. 参数校验：@NotNull / @Min 注解由 Spring 自动校验，非法请求直接返回 400
 * 2. 类型安全：编译期就能发现类型错误（比如把 skuId 传成字符串）
 * 3. 文档友好：Swagger 能自动生成接口文档
 * </pre>
 *
 * <p><b>⚠️ 为什么 quantity 最小是 1？</b></p>
 * 购物车数量为 0 应该调用删除接口而不是加入购物车，
 * 这样语义清晰，也避免数据库/Redis 中出现无意义的 0 数量记录。
 */
@Data
public class CartAddRequest {

    /** SKU ID（必填） */
    @NotNull(message = "skuId不能为空")
    private Long skuId;

    /** 加入数量（必填，最小 1） */
    @NotNull(message = "quantity不能为空")
    @Min(value = 1, message = "数量必须大于0")
    private Integer quantity;
}
