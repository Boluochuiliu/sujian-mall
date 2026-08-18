package com.sujian.module.points.controller;

import com.sujian.common.result.R;
import com.sujian.common.util.UserContext;
import com.sujian.module.points.service.PointsService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 积分控制器（用户端）
 *
 * <p><b>接口列表（对齐前端 src/api/points.ts）：</b></p>
 * <table border="1">
 *   <tr><th>接口</th><th>方法</th><th>说明</th></tr>
 *   <tr><td>GET /api/points/balance</td><td>积分余额</td><td>Redis 缓存优先</td></tr>
 *   <tr><td>GET /api/points/records</td><td>积分流水</td><td>分页查询</td></tr>
 *   <tr><td>POST /api/points/exchange</td><td>积分兑券</td><td>500分→10元券</td></tr>
 * </table>
 */
@RestController
@RequestMapping("/api/points")
@RequiredArgsConstructor
@Tag(name = "积分", description = "用户积分接口")
public class PointsController {

    private final PointsService pointsService;

    @GetMapping("/balance")
    @Operation(summary = "积分余额", description = "查询当前用户积分余额（Redis缓存加速）")
    public R<Integer> getBalance() {
        return R.ok(pointsService.getBalance(UserContext.get()));
    }

    @GetMapping("/records")
    @Operation(summary = "积分流水", description = "分页查询当前用户积分变动记录")
    public R<Map<String, Object>> getRecords(
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "10") Long pageSize) {
        return R.ok(pointsService.getRecords(UserContext.get(), page, pageSize));
    }

    @PostMapping("/exchange")
    @Operation(summary = "积分兑券", description = "500积分兑换一张10元无门槛券")
    public R<Void> exchange() {
        pointsService.exchange(UserContext.get());
        return R.ok();
    }
}
