package com.sujian.module.coupon.controller;

import com.sujian.common.result.R;
import com.sujian.module.coupon.dto.CouponCreateRequest;
import com.sujian.module.coupon.service.CouponService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 优惠券管理控制器（管理端）
 *
 * <p><b>接口列表（对齐前端 src/api/admin.ts）：</b></p>
 * <table border="1">
 *   <tr><th>接口</th><th>方法</th><th>说明</th></tr>
 *   <tr><td>GET /api/admin/coupon/list</td><td>券模板分页</td><td>管理端列表</td></tr>
 *   <tr><td>POST /api/admin/coupon</td><td>创建券模板</td><td>—</td></tr>
 *   <tr><td>PATCH /api/admin/coupon/{id}/status</td><td>启停券</td><td>—</td></tr>
 *   <tr><td>DELETE /api/admin/coupon/{id}</td><td>删除券</td><td>—</td></tr>
 * </table>
 */
@RestController
@RequestMapping("/api/admin/coupon")
@RequiredArgsConstructor
@Tag(name = "优惠券管理", description = "管理端优惠券模板接口")
public class AdminCouponController {

    private final CouponService couponService;

    @GetMapping("/list")
    @Operation(summary = "券模板分页", description = "管理端优惠券模板列表")
    public R<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "20") Long size) {
        return R.ok(couponService.adminList(page, size));
    }

    @PostMapping
    @Operation(summary = "创建券模板", description = "创建优惠券模板")
    public R<Long> create(@Valid @RequestBody CouponCreateRequest request) {
        return R.ok(couponService.createCoupon(request));
    }

    @PatchMapping("/{id}/status")
    @Operation(summary = "启停券模板", description = "0=停用 1=启用")
    public R<Void> toggleStatus(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        couponService.toggleStatus(id, body.get("status"));
        return R.ok();
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除券模板", description = "删除优惠券模板")
    public R<Void> delete(@PathVariable Long id) {
        couponService.delete(id);
        return R.ok();
    }
}
