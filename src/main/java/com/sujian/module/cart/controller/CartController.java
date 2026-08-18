package com.sujian.module.cart.controller;

import com.sujian.common.result.R;
import com.sujian.common.util.UserContext;
import com.sujian.module.cart.dto.CartAddRequest;
import com.sujian.module.cart.dto.CartItemVO;
import com.sujian.module.cart.service.CartService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 购物车控制器
 *
 * <p><b>接口列表（对齐前端 src/api/cart.ts）：</b></p>
 * <table border="1">
 *   <tr><th>接口</th><th>方法</th><th>说明</th></tr>
 *   <tr><td>POST /api/cart/add</td><td>加入购物车</td><td>body: {skuId, quantity}</td></tr>
 *   <tr><td>PUT /api/cart/{skuId}</td><td>修改数量</td><td>body: {quantity}</td></tr>
 *   <tr><td>DELETE /api/cart/{skuId}</td><td>删除商品</td><td>—</td></tr>
 *   <tr><td>GET /api/cart</td><td>获取购物车</td><td>返回 List&lt;CartItemVO&gt;</td></tr>
 *   <tr><td>DELETE /api/cart</td><td>清空购物车</td><td>—</td></tr>
 * </table>
 *
 * <p><b>权限：</b>所有购物车接口需要登录（SecurityConfig 中 /api/** authenticated()）。
 * userId 从 JWT Token 解析后写入 UserContext，这里直接读取。</p>
 */
@RestController
@RequestMapping("/api/cart")
@RequiredArgsConstructor
@Validated
@Tag(name = "购物车", description = "购物车接口（Redis Hash 存储）")
public class CartController {

    private final CartService cartService;

    /**
     * 加入购物车
     *
     * @param request 请求体（skuId + quantity）
     */
    @PostMapping("/add")
    @Operation(summary = "加入购物车", description = "将 SKU 加入当前用户的购物车，已存在则累加数量")
    public R<Void> add(@Valid @RequestBody CartAddRequest request) {
        cartService.add(UserContext.get(), request.getSkuId(), request.getQuantity());
        return R.ok();
    }

    /**
     * 修改购物车中某商品数量
     *
     * @param skuId    SKU ID（路径参数）
     * @param quantity 新数量（请求体）
     */
    @PutMapping("/{skuId}")
    @Operation(summary = "修改购物车数量", description = "修改指定 SKU 的购买数量")
    public R<Void> updateQuantity(
            @PathVariable @NotNull Long skuId,
            @Valid @RequestBody UpdateQuantityRequest quantity) {
        cartService.updateQuantity(UserContext.get(), skuId, quantity.getQuantity());
        return R.ok();
    }

    /**
     * 删除购物车中某商品
     *
     * @param skuId SKU ID
     */
    @DeleteMapping("/{skuId}")
    @Operation(summary = "删除购物车商品", description = "从购物车中移除指定 SKU")
    public R<Void> remove(@PathVariable @NotNull Long skuId) {
        cartService.remove(UserContext.get(), skuId);
        return R.ok();
    }

    /**
     * 获取购物车全部商品
     */
    @GetMapping
    @Operation(summary = "获取购物车", description = "返回当前用户购物车中的所有商品")
    public R<List<CartItemVO>> list() {
        return R.ok(cartService.list(UserContext.get()));
    }

    /**
     * 清空购物车
     */
    @DeleteMapping
    @Operation(summary = "清空购物车", description = "删除当前用户购物车的所有商品")
    public R<Void> clear() {
        cartService.clear(UserContext.get());
        return R.ok();
    }

    /**
     * 修改数量请求 DTO（内部类）
     */
    @Data
    public static class UpdateQuantityRequest {
        @NotNull(message = "quantity不能为空")
        @Min(value = 1, message = "数量必须大于0")
        private Integer quantity;
    }
}
