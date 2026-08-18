package com.sujian.module.order.mq;

/**
 * 订单 MQ 交换机与路由键常量
 *
 * <p><b>为什么单独建这个类？</b></p>
 * OrderDelayProducer 需要发送消息到交换机（sujian.topic），
 * 路由键（order.delay）。这些常量在 RabbitMQConfig 中定义，
 * 但 Producer 直接依赖配置类的常量容易造成耦合。
 * 抽出来统一管理，Producer/Consumer/Config 三方共享。
 */
public final class RabbitMQExchangeAndKey {

    /** 交换机名称（与 RabbitMQConfig.EXCHANGE 保持一致） */
    public static final String EXCHANGE = "sujian.topic";

    /** 订单延迟消息路由键（消息进入 order.delay.queue） */
    public static final String ORDER_DELAY_KEY = "order.delay";

    /** 订单死信路由键（延迟消息过期后路由到 order.dead.queue） */
    public static final String ORDER_DEAD_KEY = "order.dead";

    private RabbitMQExchangeAndKey() {
        // 工具类禁止实例化
    }
}
