package com.sujian.module.points.mq;

import com.sujian.module.order.mq.RabbitMQExchangeAndKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

/**
 * 积分发放消息生产者
 *
 * <p><b>💡 为什么封装成独立 Producer？</b></p>
 * 订单模块（OrderEventListener）只需要调用 pointsProducer.sendMessage(...)，
 * 不需要关心交换机名、路由键等 MQ 细节——解耦。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PointsProducer {

    private final RabbitTemplate rabbitTemplate;

    /**
     * 发送积分发放消息
     *
     * @param userId    用户 ID
     * @param payAmount 实付金额（积分 = floor(payAmount)）
     * @param orderId   订单 ID
     */
    public void sendMessage(Long userId, BigDecimal payAmount, Long orderId) {
        rabbitTemplate.convertAndSend(
                RabbitMQExchangeAndKey.EXCHANGE,
                "points",
                new PointsMessage(userId, payAmount, orderId)
        );
        log.info("[积分] 已发送发放消息 userId={}, payAmount={}, orderId={}", userId, payAmount, orderId);
    }
}
