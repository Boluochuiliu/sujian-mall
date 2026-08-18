package com.sujian.module.admin.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 管理后台数据看板统计
 */
@Data
public class DashboardStatsVO {
    /** 总订单数 */
    private Long totalOrders;
    /** 总销售额 */
    private BigDecimal totalSales;
    /** 总用户数 */
    private Long totalUsers;
    /** 今日订单数 */
    private Long todayOrders;
    /** 今日销售额 */
    private BigDecimal todaySales;
    /** 待处理订单数（待付款+已付款） */
    private Long pendingOrders;
    /** 低库存商品数（库存 < 10） */
    private Long lowStockCount;
}
