package com.sujian.module.seckill.mq;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 秒杀订单 MQ 生产者
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本类负责在"秒杀抢购成功"后，将建单请求发送到 MQ 队列，
 * 交由 SeckillOrderConsumer 异步执行建单逻辑（插 seckill_order → 插 orders → 插 order_item → 发延迟消息）。
 *
 * 为什么要在 Producer 层而不是直接在 Service 层发 MQ？
 *   1. 职责分离：Service 只做业务校验（限流、活动状态、Lua 脚本），不感知 MQ 细节
 *   2. 可测试性：Producer 可以单独 mock，Service 只依赖接口
 *   3. 可复用：将来其他场景（如批量秒杀）也复用同一个 Producer
 *
 * 与普通订单的区别：
 *   普通订单：下单 → 同步写 orders 表 → 发延迟 MQ
 *   秒杀订单：Lua 扣 Redis 库存 → 发 MQ → Consumer 异步写 DB
 *   原因：秒杀链路必须在 Redis 层做原子扣减，不能在 DB 层直接下单（高并发会拖垮数据库）
 * </pre>
 *
 * <p><b>⚠️ 与普通订单 Producer 的对比：</b></p>
 * <pre>
 * OrderDelayProducer（普通订单）：
 *   发送时机：事务提交后（@TransactionalEventListener）
 *   目的：延迟 30 分钟后触发超时取消检查
 *
 * SeckillOrderProducer（秒杀订单）：
 *   发送时机：Lua 脚本返回 1（扣库存成功）后立即发送
 *   目的：异步建单，避免同步写 DB 成为瓶颈
 *   队列：seckill.order.queue（普通队列，无延迟）
 * </pre>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SeckillOrderProducer {

    /**
     * RabbitMQ 模板，用于发送消息
     *
     * <p><b>💡 为什么用 RabbitTemplate 而不是自连接？</b></p>
     * <pre>
     * Spring AMQP 已经封装好了连接管理、序列化、重试逻辑。
     * 注入 RabbitTemplate 即可，不需要关心底层连接池配置。
     * </pre>
     */
    private final RabbitTemplate rabbitTemplate;

    /**
     * 发送秒杀订单建单消息到 MQ
     *
     * <p><b>⚠️ 调用时机（关键！）：</b></p>
     * <pre>
     * 必须在 Lua 脚本返回 1（扣库存成功）之后才能调用此方法。
     * 如果在 Lua 返回 0（已参与过）或 -1（库存不足）时调用，
     * 会导致大量无效消息涌入队列，Consumer 空跑，浪费资源。
     *
     * 正确调用位置（SeckillService.grab()）：
     *   Long result = redisTemplate.execute(luaScript, keys, userId.toString());
     *   if (result == 1) {
     *       producer.sendSeckillOrderMessage(msg);  // ✅ 只有这里才发
     *       return SeckillGrabVO.success();
     *   } else if (result == 0) {
     *       return SeckillGrabVO.fail("您已经参与过本次秒杀");
     *   } else {
     *       return SeckillGrabVO.fail("库存不足");
     *   }
     * </pre>
     *
     * <p><b>流程：</b></p>
     * <ol>
     *   <li>序列化 SeckillOrderMessage 为 JSON</li>
     *   <li>发送到 sujian.topic 交换机，路由键 seckill.order</li>
     *   <li>日志记录发送结果</li>
     * </ol>
     *
     * @param message 秒杀订单消息体（含 activityId, userId, skuId, seckillPrice）
     */
    public void sendSeckillOrderMessage(SeckillOrderMessage message) {
        // convertAndSend(交换机, 路由键, 消息体)
        // 交换机：sujian.topic（全局统一交换机，所有模块共享）
        // 路由键：seckill.order（绑定到 seckill.order.queue）
        // 消息体：SeckillOrderMessage（Jackson 自动序列化为 JSON）
        rabbitTemplate.convertAndSend(
                com.sujian.module.order.mq.RabbitMQExchangeAndKey.EXCHANGE,
                "seckill.order",
                message
        );
        log.info("[秒杀MQ] 已发送建单消息 activityId={}, userId={}, skuId={}, price={}",
                message.getActivityId(), message.getUserId(),
                message.getSkuId(), message.getSeckillPrice());
    }
}
