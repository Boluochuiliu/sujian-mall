package com.sujian.module.order.mq;

import com.sujian.common.constant.MQConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 订单延迟消息生产者
 *
 * <p><b>作用：</b></p>
 * 订单创建成功后，发送一条延迟消息到 order.delay.queue。
 * 该队列配置了 TTL=30 分钟，消息 30 分钟后自动成为死信，
 * 路由到 order.dead.queue，触发订单超时取消逻辑。
 *
 * <p><b>⚠️ 什么时候发送这条消息？</b></p>
 * 必须在【订单事务提交之后】发送，否则可能出现：
 *   Consumer 收到消息去查订单 → 订单还没提交 → 查不到 → 误判为已取消 ❌
 *
 * <p><b>💡 如何保证"事务提交后再发"？</b></p>
 * 两种方式：
 *   1. @TransactionalEventListener(phase = AFTER_COMMIT)（本项目采用）
 *   2. 手动 TransactionSynchronizationManager.registerSynchronization()
 * 详见 OrderServiceImpl 中的事件监听器。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderDelayProducer {

    private final RabbitTemplate rabbitTemplate;

    /**
     * 发送订单延迟消息
     *
     * @param orderId 订单 ID
     * @param orderNo 订单号
     */
    public void sendDelayMessage(Long orderId, String orderNo) {
        // convertAndSend(交换机, 路由键, 消息体)
        // 交换机：RabbitMQConfig.EXCHANGE（sujian.topic）
        // 路由键：order.delay（绑定到 order.delay.queue）
        rabbitTemplate.convertAndSend(
                RabbitMQExchangeAndKey.EXCHANGE,
                RabbitMQExchangeAndKey.ORDER_DELAY_KEY,
                new OrderDelayMessage(orderId, orderNo)
        );
        log.info("[MQ] 已发送订单延迟消息 orderId={}, orderNo={}，30分钟后自动检测超时", orderId, orderNo);
    }

    /**
     * 发送订单取消消息（用户主动取消时触发）
     *
     * <p><b>为什么取消也要发 MQ？</b></p>
     * <pre>
     * 取消订单需要回滚库存（加回 SKU 库存）。
     * 用户主动取消和超时取消都可能触发库存回滚，
     * 统一走 order.dead.queue，由 OrderTimeoutConsumer 幂等处理
     * （Redis 标记键 order:rollback:{orderId} 保证只回滚一次）。
     * </pre>
     *
     * @param orderId 订单 ID
     * @param orderNo 订单号
     */
    public void sendCancelMessage(Long orderId, String orderNo) {
        rabbitTemplate.convertAndSend(
                RabbitMQExchangeAndKey.EXCHANGE,
                RabbitMQExchangeAndKey.ORDER_DEAD_KEY,
                new OrderDelayMessage(orderId, orderNo)
        );
        log.info("[MQ] 已发送订单取消消息 orderId={}, orderNo={}，等待库存回滚", orderId, orderNo);
    }
}
