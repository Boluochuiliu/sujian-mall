package com.sujian.module.admin.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sujian.common.result.R;
import com.sujian.module.admin.dto.AdminOrderVO;
import com.sujian.module.admin.dto.AdminSpuListVO;
import com.sujian.module.admin.dto.DashboardStatsVO;
import com.sujian.module.order.entity.Order;
import com.sujian.module.order.entity.OrderItem;
import com.sujian.module.order.mapper.OrderItemMapper;
import com.sujian.module.order.mapper.OrderMapper;
import com.sujian.module.product.entity.Sku;
import com.sujian.module.product.entity.Spu;
import com.sujian.module.product.mapper.SkuMapper;
import com.sujian.module.product.mapper.SpuMapper;
import com.sujian.module.user.entity.User;
import com.sujian.module.user.mapper.UserMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 管理后台控制器
 *
 * <p><b>包含接口：</b></p>
 * <ul>
 *   <li>GET  /api/admin/product/list  - 商品分页列表（含库存统计）</li>
 *   <li>PATCH /api/admin/product/spu/{id}/status - 商品上下架</li>
 *   <li>GET  /api/admin/order/list    - 订单分页列表（含用户信息+明细）</li>
 *   <li>POST /api/admin/order/{orderNo}/ship  - 管理员发货</li>
 *   <li>POST /api/admin/order/{orderNo}/cancel - 管理员取消订单</li>
 *   <li>GET  /api/admin/user/list     - 用户分页列表</li>
 *   <li>PATCH /api/admin/user/{id}/status  - 用户启用/禁用</li>
 *   <li>GET  /api/admin/dashboard/stats - 数据概览</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@Tag(name = "管理后台", description = "管理员专用接口，需要 ROLE_ADMIN")
public class AdminController {

    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final UserMapper userMapper;

    // ──────────────────────────────────────────────
    // 商品管理
    // ──────────────────────────────────────────────

    /**
     * 分页查询商品列表（管理后台）
     *
     * <p><b>与普通商品列表的区别：</b></p>
     * <ul>
     *   <li>普通列表只返回上架商品（status=1）</li>
     *   <li>管理后台可以查所有状态的商品（包括下架的）</li>
     *   <li>额外返回 totalStock（总库存）和 totalSold（总销量）</li>
     * </ul>
     */
    @GetMapping("/product/list")
    @Operation(summary = "商品分页列表", description = "管理后台商品列表，含库存统计")
    public R<?> listProducts(
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "20") Long size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status) {
        LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<>();
        if (status != null) wrapper.eq(Spu::getStatus, status);
        if (keyword != null && !keyword.isBlank()) wrapper.like(Spu::getName, keyword);
        wrapper.orderByDesc(Spu::getCreatedAt);

        Page<Spu> pageObj = new Page<>(page, size);
        Page<Spu> result = spuMapper.selectPage(pageObj, wrapper);

        List<AdminSpuListVO> list = result.getRecords().stream().map(spu -> {
            AdminSpuListVO vo = new AdminSpuListVO();
            vo.setId(spu.getId());
            vo.setName(spu.getName());
            vo.setCategoryId(spu.getCategoryId());
            vo.setImage(spu.getImage());
            vo.setStatus(spu.getStatus());
            vo.setDescription(spu.getDescription());
            vo.setCreatedAt(spu.getCreatedAt());

            // 查询该商品所有 SKU（含上下架状态）
            List<Sku> skus = skuMapper.selectList(new LambdaQueryWrapper<Sku>().eq(Sku::getSpuId, spu.getId()));
            vo.setSkus(skus.stream().map(s -> {
                AdminSpuListVO.AdminSkuItemVO item = new AdminSpuListVO.AdminSkuItemVO();
                item.setId(s.getId());
                item.setSpec(s.getSpec());
                item.setPrice(s.getPrice());
                item.setStock(s.getStock());
                item.setImage(s.getImage());
                return item;
            }).collect(Collectors.toList()));

            // 计算总库存
            int totalStock = skus.stream().mapToInt(s -> s.getStock() == null ? 0 : s.getStock()).sum();
            vo.setTotalStock(totalStock);
            vo.setTotalSold(0);
            return vo;
        }).collect(Collectors.toList());

        return R.ok(new HashMap<String, Object>() {{
            put("list", list);
            put("total", result.getTotal());
        }});
    }

    /**
     * 商品上下架
     *
     * <p><b>⚠️ 为什么不用逻辑删除？</b></p>
     * 下架只是让商品对前端不可见，数据仍需保留以便恢复。
     * 所以用 UPDATE status=0/1 而不是 deleteById。
     */
    @PatchMapping("/product/spu/{id}/status")
    @Operation(summary = "商品上下架", description = "切换商品上架/下架状态")
    public R<Void> toggleProductStatus(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        Integer status = body.get("status");
        if (status == null) return R.fail("状态值不能为空");
        Spu spu = spuMapper.selectById(id);
        if (spu == null) return R.fail("商品不存在");
        spu.setStatus(status);
        spuMapper.updateById(spu);
        // 同步更新所有 SKU 状态（用 UpdateWrapper，LambdaQueryWrapper 没有 set()）
        skuMapper.update(null, new UpdateWrapper<Sku>()
                .eq("spu_id", id).set("status", status));
        return R.ok();
    }

    // ──────────────────────────────────────────────
    // 订单管理
    // ──────────────────────────────────────────────

    /**
     * 分页查询订单列表
     */
    @GetMapping("/order/list")
    @Operation(summary = "订单分页列表", description = "管理后台订单列表，含用户信息和商品明细")
    public R<?> listOrders(
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "20") Long size,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String keyword) {
        LambdaQueryWrapper<Order> wrapper = new LambdaQueryWrapper<>();
        if (status != null) wrapper.eq(Order::getStatus, status);
        if (keyword != null && !keyword.isBlank()) {
            wrapper.like(Order::getOrderNo, keyword);
        }
        wrapper.orderByDesc(Order::getCreatedAt);

        Page<Order> result = orderMapper.selectPage(new Page<>(page, size), wrapper);

        List<AdminOrderVO> list = result.getRecords().stream().map(order -> {
            AdminOrderVO vo = new AdminOrderVO();
            vo.setId(order.getId());
            vo.setOrderNo(order.getOrderNo());
            vo.setUserId(order.getUserId());
            vo.setTotalAmount(order.getTotalAmount());
            vo.setDiscountAmount(order.getDiscountAmount());
            vo.setCouponAmount(order.getCouponAmount());
            vo.setPointsDeduct(order.getPointsDeduct());
            vo.setPointsCost(order.getPointsCost());
            vo.setPayAmount(order.getPayAmount());
            vo.setStatus(order.getStatus());
            vo.setExpireTime(order.getExpireTime());
            vo.setPaidAt(order.getPaidAt());
            vo.setCreatedAt(order.getCreatedAt());

            // 查询用户信息
            User user = userMapper.selectById(order.getUserId());
            if (user != null) {
                vo.setUserName(user.getUsername());
                vo.setUserPhone(user.getPhone());
            }

            // 查询订单明细
            List<OrderItem> items = orderItemMapper.selectList(
                    new LambdaQueryWrapper<OrderItem>().eq(OrderItem::getOrderId, order.getId()));
            vo.setItems(items.stream().map(item -> {
                AdminOrderVO.AdminOrderItemVO itemVO = new AdminOrderVO.AdminOrderItemVO();
                itemVO.setId(item.getId());
                itemVO.setSkuId(item.getSkuId());
                itemVO.setName(item.getName());
                itemVO.setImage(item.getImage());
                itemVO.setSpec(item.getSpec());
                itemVO.setPrice(item.getPrice());
                itemVO.setQuantity(item.getQuantity());
                itemVO.setSubtotal(item.getSubtotal());
                return itemVO;
            }).collect(Collectors.toList()));

            return vo;
        }).collect(Collectors.toList());

        return R.ok(new HashMap<String, Object>() {{
            put("list", list);
            put("total", result.getTotal());
        }});
    }

    /**
     * 管理员发货
     *
     * <p><b>状态流转：</b>1(已付款) → 2(已发货)</p>
     */
    @PostMapping("/order/{orderNo}/ship")
    @Operation(summary = "管理员发货", description = "将订单状态从已付款改为已发货")
    public R<Void> shipOrder(@PathVariable String orderNo) {
        Order order = orderMapper.selectOne(new LambdaQueryWrapper<Order>().eq(Order::getOrderNo, orderNo));
        if (order == null) return R.fail("订单不存在");
        if (order.getStatus() != 1) return R.fail("只有已付款订单才能发货");
        order.setStatus(2);
        orderMapper.updateById(order);
        return R.ok();
    }

    /**
     * 管理员取消订单
     *
     * <p><b>注意：</b>P2 阶段完善后需要在此处恢复库存（MQ 异步回滚）</p>
     */
    @PostMapping("/order/{orderNo}/cancel")
    @Operation(summary = "管理员取消订单", description = "取消订单并恢复库存")
    public R<Void> cancelOrder(@PathVariable String orderNo) {
        Order order = orderMapper.selectOne(new LambdaQueryWrapper<Order>().eq(Order::getOrderNo, orderNo));
        if (order == null) return R.fail("订单不存在");
        if (order.getStatus() == 3 || order.getStatus() == 4) return R.fail("订单已结束，无法取消");
        order.setStatus(4);
        order.setCancelReason("管理员手动取消");
        orderMapper.updateById(order);
        // ⚠️ P2 阶段需要在这里触发 MQ 消息，异步恢复 SKU 库存
        return R.ok();
    }

    // ──────────────────────────────────────────────
    // 用户管理
    // ──────────────────────────────────────────────

    /**
     * 分页查询用户列表
     */
    @GetMapping("/user/list")
    @Operation(summary = "用户分页列表", description = "管理后台用户列表")
    public R<?> listUsers(
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "20") Long size,
            @RequestParam(required = false) String keyword) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            wrapper.and(w -> w.like(User::getUsername, keyword).or().like(User::getPhone, keyword));
        }
        wrapper.orderByDesc(User::getCreatedAt);

        Page<User> result = userMapper.selectPage(new Page<>(page, size), wrapper);

        List<?> list = result.getRecords().stream().map(u -> {
            java.util.HashMap<String, Object> vo = new java.util.HashMap<>();
            vo.put("id", u.getId());
            vo.put("username", u.getUsername());
            vo.put("phone", u.getPhone());
            vo.put("email", u.getEmail());
            vo.put("levelCode", u.getLevelCode());
            vo.put("totalSpent", u.getTotalSpent());
            vo.put("pointsBalance", u.getPointsBalance());
            vo.put("role", u.getRole());
            vo.put("status", u.getStatus());
            vo.put("createdAt", u.getCreatedAt());
            return vo;
        }).collect(Collectors.toList());

        return R.ok(new HashMap<String, Object>() {{
            put("list", list);
            put("total", result.getTotal());
        }});
    }

    /**
     * 用户启用/禁用
     */
    @PatchMapping("/user/{id}/status")
    @Operation(summary = "用户状态切换", description = "启用或禁用用户账号")
    public R<Void> toggleUserStatus(@PathVariable Long id, @RequestBody Map<String, Integer> body) {
        Integer status = body.get("status");
        if (status == null) return R.fail("状态值不能为空");
        User user = userMapper.selectById(id);
        if (user == null) return R.fail("用户不存在");
        user.setStatus(status);
        userMapper.updateById(user);
        return R.ok();
    }

    // ──────────────────────────────────────────────
    // 数据看板
    // ──────────────────────────────────────────────

    /**
     * 数据概览统计
     */
    @GetMapping("/dashboard/stats")
    @Operation(summary = "数据概览", description = "返回平台核心统计数据")
    public R<DashboardStatsVO> dashboardStats() {
        DashboardStatsVO stats = new DashboardStatsVO();

        // 总订单数
        stats.setTotalOrders(orderMapper.selectCount(null));

        // 总销售额（已完成订单的 payAmount 之和）
        BigDecimal totalSales = orderMapper.selectList(
                new LambdaQueryWrapper<Order>().eq(Order::getStatus, 3)
        ).stream()
                .map(Order::getPayAmount)
                .filter(a -> a != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        stats.setTotalSales(totalSales);

        // 总用户数
        stats.setTotalUsers(userMapper.selectCount(null));

        // 今日数据
        LocalDate today = LocalDate.now();
        LocalDateTime todayStart = today.atStartOfDay();
        LocalDateTime todayEnd = today.plusDays(1).atStartOfDay();

        Long todayOrders = orderMapper.selectCount(
                new LambdaQueryWrapper<Order>()
                        .ge(Order::getCreatedAt, todayStart)
                        .lt(Order::getCreatedAt, todayEnd)
        );
        stats.setTodayOrders(todayOrders);

        BigDecimal todaySales = orderMapper.selectList(
                new LambdaQueryWrapper<Order>()
                        .ge(Order::getCreatedAt, todayStart)
                        .lt(Order::getCreatedAt, todayEnd)
                        .in(Order::getStatus, 1, 2, 3)
        ).stream()
                .map(Order::getPayAmount)
                .filter(a -> a != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        stats.setTodaySales(todaySales);

        // 待处理订单（待付款 + 已付款）
        stats.setPendingOrders(orderMapper.selectCount(
                new LambdaQueryWrapper<Order>().in(Order::getStatus, 0, 1)
        ));

        // 低库存商品（库存 < 10）
        List<Sku> lowStockSkus = skuMapper.selectList(
                new LambdaQueryWrapper<Sku>().lt(Sku::getStock, 10).eq(Sku::getStatus, 1)
        );
        // 按 spuId 去重
        stats.setLowStockCount((long) lowStockSkus.stream().map(Sku::getSpuId).distinct().count());

        return R.ok(stats);
    }
}
