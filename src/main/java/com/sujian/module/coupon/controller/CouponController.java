package com.sujian.module.coupon.controller;

import com.sujian.common.result.R;
import com.sujian.common.util.UserContext;
import com.sujian.module.coupon.dto.CouponVO;
import com.sujian.module.coupon.dto.UserCouponVO;
import com.sujian.module.coupon.service.CouponService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 优惠券控制器（用户端）
 *
 * <p><b>接口列表（对齐前端 src/api/coupon.ts）：</b></p>
 * <table border="1">
 *   <tr><th>接口</th><th>方法</th><th>说明</th></tr>
 *   <tr><td>GET /api/coupon/list</td><td>限量券列表</td><td>展示今日可抢的券</td></tr>
 *   <tr><td>GET /api/coupon/my</td><td>我的券</td><td>含券面信息</td></tr>
 *   <tr><td>POST /api/coupon/flash/{couponId}</td><td>抢券</td><td>Lua 原子 + MQ 异步落库</td></tr>
 * </table>
 */
@RestController
@RequestMapping("/api/coupon")
@RequiredArgsConstructor
@Tag(name = "优惠券", description = "用户优惠券接口")
public class CouponController {

    private final CouponService couponService;

    @GetMapping("/list")
    @Operation(summary = "限量券列表", description = "返回当前启用且限量的优惠券")
    public R<List<CouponVO>> list() {
        return R.ok(couponService.listFlashCoupons());
    }

    @GetMapping("/my")
    @Operation(summary = "我的优惠券", description = "当前用户持有的优惠券（含模板信息）")
    public R<List<UserCouponVO>> my() {
        return R.ok(couponService.myCoupons(UserContext.get()));
    }

    @PostMapping("/flash/{couponId}")
    @Operation(summary = "抢券", description = "限量抢券（Lua原子扣减+MQ异步落库）")
    public R<Void> flash(@PathVariable Long couponId) {
        couponService.flash(UserContext.get(), couponId);
        return R.ok();
    }
}
