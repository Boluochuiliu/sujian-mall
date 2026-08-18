package com.sujian.module.order.event;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 订单创建成功事件
 *
 * <p><b>为什么需要事件？</b></p>
 * <pre>
 * 订单创建事务中有两个"收尾动作"不能在事务内做：
 *   1. 发送 MQ 延迟消息（30分钟超时检测）
 *   2. 清空购物车
 *
 * 为什么不能在事务内做？
 *   1. MQ 消息如果先于 DB 提交到达 Consumer，Consumer 查订单会查不到
 *   2. 购物车如果先清空，但事务回滚了，用户购物车就丢了
 *
 * 所以：在事务方法内 publishEvent(OrderCreatedEvent)，
 * 由 @TransactionalEventListener(AFTER_COMMIT) 在【事务提交成功后】执行收尾。
 * </pre>
 *
 * <p><b>事件携带什么数据？</b></p>
 * 只需携带事后处理需要的最小数据：
 * - userId：清空购物车需要
 * - orderId / orderNo：发送延迟消息需要
 */
@Getter
@AllArgsConstructor
public class OrderCreatedEvent {

    /** 下单用户 ID（用于清空购物车） */
    private final Long userId;

    /** 订单 ID（用于发送延迟消息） */
    private final Long orderId;

    /** 订单号 */
    private final String orderNo;
}
