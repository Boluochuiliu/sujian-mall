package com.sujian.config;

import com.sujian.common.constant.MQConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ 配置类
 *
 * <p><b>P2 阶段启用：</b></p>
 * 订单模块需要 MQ 实现"订单超时自动取消"（30 分钟未支付 → 死信队列 → 取消订单）。
 * 本地 RabbitMQ 服务已在运行（D:\develop\rabbitmq\rabbitmq_server-4.3.4）。
 *
 * <p><b>为什么要配置交换机和队列？</b></p>
 * <pre>
 * RabbitMQ 的工作模式：
 *   Producer（生产者）→ Exchange（交换机）→ Queue（队列）→ Consumer（消费者）
 *
 * 交换机负责接收消息，并根据路由键（routing key）将消息路由到一个或多个队列。
 * 本项目使用 Topic 交换机，支持通配符路由：
 *   - "*"（星号）匹配一个单词
 *   - "#"（井号）匹配零个或多个单词
 *
 * 示例：
 *   routing key "order.delay" 可以匹配 binding key "order.#"
 *   routing key "order.dead.cancel" 也可以匹配 binding key "order.#"
 * </pre>
 *
 * <p><b>延迟队列的实现方式：</b></p>
 * <pre>
 * RabbitMQ 本身没有延迟队列，需要用"死信队列"模拟：
 *   1. 创建 order.delay.queue，设置 TTL=30分钟
 *   2. 配置死信交换机（sujian.topic）和死信路由键（order.dead）
 *   3. 消息在 delay queue 中等待 30 分钟
 *   4. 过期后成为死信，被路由到 order.dead.queue
 *   5. OrderTimeoutConsumer 监听 order.dead.queue，处理超时取消逻辑
 *
 * 流程图：
 *   下单 → 发送消息到 order.delay.queue（TTL 30min）
 *        → 30分钟后消息过期 → 路由到 order.dead.queue
 *        → Consumer 消费 → 检查订单状态 → 未支付则取消
 *
 * 💡 为什么不安装官方延迟插件（rabbitmq_delayed_message_exchange）？
 *   调研结论（见 docs/P2技术选型调研.md）：插件方案配置更简单、精度更高，
 *   但需要额外安装插件并重启 RabbitMQ。
 *   本项目选择 TTL+死信方案，原因：
 *     1. 教学价值：学员能真正理解延迟队列的原理（TTL/死信/路由）
 *     2. 零依赖：不需要动本地 RabbitMQ 环境
 *     3. 现有配置已按此方案实现
 * </pre>
 */
@Slf4j              // Lombok：自动生成 log 字段，用于打印日志
@Configuration      // 标记为配置类
public class RabbitMQConfig {

    /**
     * 统一交换机名称（Topic 类型）
     *
     * <p>为什么用 Topic 而不是 Direct？</p>
     * Topic 支持通配符路由，更灵活。比如可以设置一个 binding key 为 "*.order.*"，
     * 能匹配所有包含 "order" 的路由键。
     */
    public static final String EXCHANGE = "sujian.topic";

    // ==================== 订单延迟队列（死信队列方案）====================

    /**
     * 订单超时延迟队列
     *
     * <p><b>队列参数说明：</b></p>
     * <ul>
     *   <li>durable(true)：队列持久化，RabbitMQ 重启后队列仍然存在</li>
     *   <li>ttl(1800000)：消息 TTL 30 分钟（单位：毫秒），超时后消息成为死信</li>
     *   <li>deadLetterExchange：死信路由到的交换机</li>
     *   <li>deadLetterRoutingKey：死信路由键</li>
     * </ul>
     *
     * <p><b>为什么 TTL 要设在队列上而不是消息上？</b></p>
     * 队列级 TTL 对整个队列的所有消息生效，消息级 TTL 可以针对单条消息设置不同时间。
     * 本项目所有订单超时时间都是 30 分钟，所以用队列级 TTL 更简单。
     */
    @Bean
    public Queue orderDelayQueue() {
        return QueueBuilder.durable(MQConstants.ORDER_DELAY_QUEUE)
                .ttl(1800000)  // 30 分钟 = 30 * 60 * 1000 毫秒
                .deadLetterExchange(EXCHANGE)
                .deadLetterRoutingKey("order.dead")
                .build();
    }

    /**
     * 延迟队列绑定：将 order.delay.queue 绑定到交换机，路由键为 "order.delay"
     *
     * <p><b>绑定关系说明：</b></p>
     * <pre>
     *   生产者发送消息时指定 routing key = "order.delay"
     *   → 交换机根据 binding key = "order.delay" 匹配
     *   → 消息进入 order.delay.queue
     *   → 30 分钟后消息过期，成为死信
     *   → 死信被路由到交换机的 routing key = "order.dead"
     *   → 匹配 binding key = "order.dead"
     *   → 消息进入 order.dead.queue
     * </pre>
     */
    @Bean
    public Binding orderDelayBinding() {
        return BindingBuilder.bind(orderDelayQueue())
                .to(topicExchange())      // 绑定到 Topic 交换机
                .with("order.delay");     // 路由键
    }

    /**
     * 订单取消/库存回滚队列
     *
     * <p><b>这个队列的作用：</b></p>
     * 接收来自 order.delay.queue 的死信消息，统一处理：
     *   1. 检查订单状态
     *   2. 未支付则取消订单
     *   3. 回滚库存
     */
    @Bean
    public Queue orderDeadQueue() {
        return QueueBuilder.durable(MQConstants.ORDER_DEAD_QUEUE).build();
    }

    @Bean
    public Binding orderDeadBinding() {
        return BindingBuilder.bind(orderDeadQueue())
                .to(topicExchange())
                .with("order.dead");
    }

    // ==================== 秒杀订单队列 ====================

    @Bean
    public Queue seckillOrderQueue() {
        return QueueBuilder.durable(MQConstants.SECKILL_ORDER_QUEUE).build();
    }

    @Bean
    public Binding seckillOrderBinding() {
        return BindingBuilder.bind(seckillOrderQueue())
                .to(topicExchange())
                .with("seckill.order");
    }

    // ==================== 积分发放队列 ====================

    @Bean
    public Queue pointsQueue() {
        return QueueBuilder.durable(MQConstants.POINTS_QUEUE).build();
    }

    @Bean
    public Binding pointsBinding() {
        return BindingBuilder.bind(pointsQueue())
                .to(topicExchange())
                .with("points");
    }

    // ==================== ES 同步队列 ====================

    @Bean
    public Queue esSyncQueue() {
        return QueueBuilder.durable(MQConstants.ES_SYNC_QUEUE).build();
    }

    @Bean
    public Binding esSyncBinding() {
        return BindingBuilder.bind(esSyncQueue())
                .to(topicExchange())
                .with("es.sync");
    }

    // ==================== 优惠券抢券队列 ====================

    @Bean
    public Queue couponFlashQueue() {
        return QueueBuilder.durable(MQConstants.COUPON_FLASH_QUEUE).build();
    }

    @Bean
    public Binding couponFlashBinding() {
        return BindingBuilder.bind(couponFlashQueue())
                .to(topicExchange())
                .with("coupon.flash");
    }

    // ==================== 会员升级队列 ====================

    @Bean
    public Queue memberUpgradeQueue() {
        return QueueBuilder.durable(MQConstants.MEMBER_UPGRADE_QUEUE).build();
    }

    @Bean
    public Binding memberUpgradeBinding() {
        return BindingBuilder.bind(memberUpgradeQueue())
                .to(topicExchange())
                .with("member.upgrade");
    }

    // ==================== 公共 Bean ====================

    /**
     * 创建 Topic 交换机
     *
     * <p><b>交换机类型对比：</b></p>
     * <table border="1">
     *   <tr><th>类型</th><th>路由规则</th><th>适用场景</th></tr>
     *   <tr><td>Direct</td><td>精确匹配路由键</td><td>简单场景</td></tr>
     *   <tr><td>Topic</td><td>通配符匹配</td><td>本项目使用，灵活</td></tr>
     *   <tr><td>Fanout</td><td>广播给所有队列</td><td>日志收集</td></tr>
     *   <tr><td>Headers</td><td>匹配消息头</td><td>特殊场景</td></tr>
     * </table>
     */
    @Bean
    public TopicExchange topicExchange() {
        return new TopicExchange(EXCHANGE);
    }

    /**
     * JSON 消息转换器
     *
     * <p><b>为什么需要 MessageConverter？</b></p>
     * RabbitMQ 默认使用 JDK 序列化（ObjectInputStream），有两个问题：
     *   1. 消费方必须是 Java 应用（其他语言无法解析）
     *   2. 有版本兼容问题（序列化时的类结构变化会导致反序列化失败）
     *
     * Jackson2JsonMessageConverter 将消息序列化为 JSON 字符串，
     * 任何语言都能解析，且可读性好，便于调试。
     */
    @Bean
    public MessageConverter messageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    /**
     * 配置 RabbitTemplate
     *
     * <p><b>为什么需要手动配置？</b></p>
     * Spring Boot 自动配置的 RabbitTemplate 使用 JDK 序列化。
     * 我们覆盖它，使用 JSON 序列化。
     *
     * @param connectionFactory Redis 连接工厂（Spring Boot 自动注入）
     * @param messageConverter  消息转换器（上面定义的 JSON 转换器）
     * @return 配置好的 RabbitTemplate
     */
    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory, MessageConverter messageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(messageConverter);  // 设置 JSON 转换器
        return template;
    }
}
