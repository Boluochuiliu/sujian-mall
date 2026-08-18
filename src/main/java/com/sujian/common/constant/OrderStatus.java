package com.sujian.common.constant;

/**
 * 订单状态常量接口
 *
 * <p><b>为什么用 interface 而不是 enum？</b></p>
 * <pre>
 * 两种方案对比：
 *
 * 方案1：enum（枚举）
 *   public enum OrderStatus { PENDING(0), PAID(1), ... }
 *   优点：类型安全，编译期检查
 *   缺点：需要额外处理映射，与数据库 int 字段交互稍麻烦
 *
 * 方案2：interface（常量接口）
 *   public interface OrderStatus { int PENDING = 0; ... }
 *   优点：简单直接，int 直接对应数据库值，无需转换
 *   缺点：缺少类型安全（可以传任意 int）
 *
 * 本项目选择 interface，因为：
 *   1. 订单状态在数据库中就是 TINYINT，直接用 int 最匹配
 *   2. 初学者更容易理解
 *   3. 后续可以平滑迁移到 enum
 * </pre>
 *
 * <p><b>订单状态机：</b></p>
 * <pre>
 *                    ┌─────────────────────────────────┐
 *                    │                                 │
 *   待付款(0) ─────→ 已付款(1) ─────→ 已发货(2) ────→ 已完成(3)
 *       ↑              │
 *       │              ↓
 *       └──────── 已取消(4)
 *
 * 流转规则：
 *   - 待付款 → 已付款：用户支付
 *   - 待付款 → 已取消：超时未支付（30分钟）或用户主动取消
 *   - 已付款 → 已取消：用户申请退款
 *   - 已付款 → 已发货：商家发货
 *   - 已发货 → 已完成：用户确认收货
 * </pre>
 */
public interface OrderStatus {
    /** 待付款：订单创建后，等待用户支付 */
    int PENDING    = 0;

    /** 已付款：用户已完成支付，等待发货 */
    int PAID       = 1;

    /** 已发货：商家已发货，等待用户确认收货 */
    int SHIPPED    = 2;

    /** 已完成：用户已确认收货，订单结束 */
    int FINISHED   = 3;

    /** 已取消：订单被取消（超时未支付或用户主动取消） */
    int CANCELLED  = 4;
}
