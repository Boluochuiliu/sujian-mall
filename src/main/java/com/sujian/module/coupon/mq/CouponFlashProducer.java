package com.sujian.module.coupon.mq;

import com.sujian.module.order.mq.RabbitMQExchangeAndKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 抢券消息生产者
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponFlashProducer {

    private final RabbitTemplate rabbitTemplate;

    /**
     * 发送抢券成功消息
     *
     * @param couponId 优惠券模板 ID
     * @param userId   抢券用户 ID
     */
    public void sendMessage(Long couponId, Long userId) {
        rabbitTemplate.convertAndSend(
                RabbitMQExchangeAndKey.EXCHANGE,
                "coupon.flash",
                new CouponFlashMessage(couponId, userId)
        );
        log.info("[抢券] 已发送成功消息 couponId={}, userId={}", couponId, userId);
    }
}
