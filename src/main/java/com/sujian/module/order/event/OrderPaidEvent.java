package com.sujian.module.order.event;

import lombok.Getter;
import lombok.AllArgsConstructor;

import java.math.BigDecimal;

/**
 * 订单支付成功事件（P5 积分发放触发源）
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本事件是积分体系（P5）与订单模块的连接点：
 *   1. OrderServiceImpl.pay() 支付成功后 publishEvent(this)
 *   2. OrderEventListener(@TransactionalEventListener(AFTER_COMMIT)) 监听事件
 *      → pointsProducer.sendMessage(userId, payAmount, orderId)
 *   3. 消息进入 points.queue → PointsConsumer 异步写库
 *
 * ⚠️ 为什么需要这个事件类而不是直接调 Producer？
 *   解耦：OrderService 不直接依赖 PointsProducer，符合单一职责原则。
 *   通过 Spring 事件机制，支付成功 → 积分发放完全异步解耦。
 *
 * 类比 OrderCreatedEvent / OrderCancelledEvent：
 *   都是"业务状态变更 → 发布事件 → Listener 异步处理"模式。
 * </pre>
 */
@Getter
@AllArgsConstructor
public class OrderPaidEvent {

    /** 支付用户 ID */
    private final Long userId;

    /** 订单实付金额（用于计算发放积分数 = floor(payAmount)） */
    private final BigDecimal payAmount;

    /** 支付订单 ID（用于幂等查重：source='order_pay', source_id=orderId） */
    private final Long orderId;
}
