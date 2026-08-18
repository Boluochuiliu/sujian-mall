package com.sujian.module.order.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sujian.common.result.R;
import com.sujian.common.util.UserContext;
import com.sujian.module.order.dto.OrderCreateRequest;
import com.sujian.module.order.dto.OrderDTO;
import com.sujian.module.order.entity.Order;
import com.sujian.module.order.mapper.OrderMapper;
import com.sujian.module.order.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 订单控制器（用户端）
 *
 * <p><b>接口列表（对齐前端 src/api/order.ts）：</b></p>
 * <table border="1">
 *   <tr><th>接口</th><th>方法</th><th>说明</th></tr>
 *   <tr><td>POST /api/order/create</td><td>创建订单</td><td>body: {couponId?, pointsDeduct?, items?}</td></tr>
 *   <tr><td>GET /api/order/list</td><td>订单列表</td><td>params: page, pageSize, status</td></tr>
 *   <tr><td>GET /api/order/{orderNo}</td><td>订单详情</td><td>—</td></tr>
 *   <tr><td>POST /api/order/pay</td><td>支付订单</td><td>params: orderNo</td></tr>
 *   <tr><td>POST /api/order/cancel</td><td>取消订单</td><td>params: orderNo, body: {reason?}</td></tr>
 * </table>
 *
 * <p><b>权限：</b>所有订单接口需要登录（/api/** authenticated()）。</p>
 *
 * <p><b>⚠️ 订单分页参数名注意：</b></p>
 * 前端传的是 pageSize，后端用 @RequestParam("pageSize") 接收，
 * 不要用 size（商品列表接口用 size，是 P1 的遗留差异）。
 */
@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
@Tag(name = "订单", description = "用户订单接口")
public class OrderController {

    private final OrderService orderService;
    private final OrderMapper orderMapper;

    /**
     * 创建订单
     *
     * @param request 创建请求（优惠券/积分/立即购买）
     * @return 订单信息
     */
    @PostMapping("/create")
    @Operation(summary = "创建订单", description = "从购物车或立即购买创建订单（事务+乐观锁扣库存）")
    public R<OrderDTO> createOrder(@RequestBody OrderCreateRequest request) {
        return R.ok(orderService.createOrder(UserContext.get(), request));
    }

    /**
     * 订单分页列表
     *
     * <p><b>为什么在 Controller 直接查 Mapper？</b></p>
     * 列表查询是纯读操作，没有业务逻辑（无事务、无校验），
     * 直接查 Mapper 更简洁。只有复杂业务才进 Service。
     *
     * @param page     页码（默认1）
     * @param pageSize 每页条数（默认10）
     * @param status   订单状态（可选，不传查全部）
     * @return {list, total, page, pageSize}
     */
    @GetMapping("/list")
    @Operation(summary = "订单列表", description = "当前用户订单分页列表，可按状态筛选")
    public R<Map<String, Object>> list(
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "10") Long pageSize,
            @RequestParam(required = false) Integer status) {

        Long userId = UserContext.get();

        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<Order>()
                .eq(Order::getUserId, userId)           // 只能看自己的订单
                .orderByDesc(Order::getCreatedAt);      // 最新在前
        if (status != null) {
            wrapper.eq(Order::getStatus, status);
        }

        Page<Order> result = orderMapper.selectPage(new Page<>(page, pageSize), wrapper);

        Map<String, Object> data = new HashMap<>();
        data.put("list", result.getRecords());
        data.put("total", result.getTotal());
        data.put("page", result.getCurrent());
        data.put("pageSize", result.getSize());
        return R.ok(data);
    }

    /**
     * 订单详情
     *
     * @param orderNo 订单号
     * @return 订单详情（含明细）
     */
    @GetMapping("/{orderNo}")
    @Operation(summary = "订单详情", description = "根据订单号查询订单详情（含商品明细）")
    public R<OrderDTO> detail(@PathVariable String orderNo) {
        return R.ok(orderService.getDetail(UserContext.get(), orderNo));
    }

    /**
     * 支付订单（模拟支付）
     *
     * @param orderNo 订单号
     */
    @PostMapping("/pay")
    @Operation(summary = "支付订单", description = "模拟支付：待付款订单直接置为已付款")
    public R<Void> pay(@RequestParam String orderNo) {
        orderService.pay(UserContext.get(), orderNo);
        return R.ok();
    }

    /**
     * 取消订单
     *
     * @param orderNo 订单号
     * @param body    可选的取消原因 {reason: "..."}
     */
    @PostMapping("/cancel")
    @Operation(summary = "取消订单", description = "取消待付款/已付款订单（乐观锁防重复取消）")
    public R<Void> cancel(@RequestParam String orderNo,
                          @RequestBody(required = false) Map<String, String> body) {
        String reason = body != null ? body.get("reason") : null;
        orderService.cancel(UserContext.get(), orderNo, reason);
        return R.ok();
    }
}
