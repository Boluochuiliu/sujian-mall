package com.sujian.module.order.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sujian.module.order.entity.Order;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

/**
 * 订单 Mapper 接口
 *
 * <p><b>为什么自定义 updatePay / updateCancel？</b></p>
 * <pre>
 * 订单状态流转必须用"乐观锁条件更新"：
 *   UPDATE ... WHERE order_no=? AND status=0
 *
 * 这样做的意义：
 *   1. 支付接口：两个并发请求同时支付，只有一个能成功（防重复支付）
 *   2. 取消接口：超时取消和用户取消并发，只有一个能成功（防重复取消）
 *
 * 如果用 selectById + 内存改状态 + updateById，会存在"覆盖写"问题：
 *   线程A读到 status=0 → 改 status=1
 *   线程B也读到 status=0 → 改 status=4（覆盖了A的修改）
 * </pre>
 */
@Mapper
public interface OrderMapper extends BaseMapper<Order> {

    /**
     * 支付：待付款(0) → 已付款(1)
     *
     * <p><b>SQL：</b></p>
     * <pre>
     * UPDATE orders SET status=1, paid_at=#{now}
     * WHERE order_no=#{orderNo} AND status=0
     * </pre>
     *
     * @param orderNo 订单号
     * @param now     支付时间
     * @return 影响行数：1=支付成功，0=订单状态已变（已支付/已取消）
     */
    @Update("UPDATE orders SET status = 1, paid_at = #{now} " +
            "WHERE order_no = #{orderNo} AND status = 0")
    int updatePay(@Param("orderNo") String orderNo, @Param("now") LocalDateTime now);

    /**
     * 取消：待付款(0)/已付款(1) → 已取消(4)
     *
     * <p><b>为什么 status IN (0,1)？</b></p>
     * 待付款取消（不想买了）+ 已付款取消（申请退款）都允许。
     * 已发货/已完成/已取消的订单不允许再取消。
     *
     * @param orderNo 订单号
     * @param reason  取消原因
     * @return 影响行数：1=取消成功，0=订单状态已变
     */
    @Update("UPDATE orders SET status = 4, cancel_reason = #{reason} " +
            "WHERE order_no = #{orderNo} AND status IN (0, 1)")
    int updateCancel(@Param("orderNo") String orderNo, @Param("reason") String reason);

    /**
     * 超时自动取消（OrderTimeoutConsumer 使用）
     *
     * <p><b>与 updateCancel 的区别：</b></p>
     * <ul>
     *   <li>updateCancel：按 order_no 查（用户主动取消）</li>
     *   <li>updateTimeoutCancel：按 id 查（Consumer 只有 orderId）</li>
     * </ul>
     *
     * <p><b>为什么也加 status=0 条件？</b></p>
     * 防止并发：用户主动取消的同时订单超时，
     * 只有一方能 UPDATE 成功（另一方影响行数=0，直接跳过）。
     *
     * @param orderId 订单 ID
     * @return 影响行数：1=取消成功，0=订单状态已变
     */
    @Update("UPDATE orders SET status = 4, cancel_reason = '超时未支付' " +
            "WHERE id = #{orderId} AND status = 0")
    int updateTimeoutCancel(@Param("orderId") Long orderId);
}
