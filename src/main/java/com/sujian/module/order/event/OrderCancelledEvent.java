package com.sujian.module.order.event;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 订单取消事件
 *
 * <p><b>为什么需要这个事件？</b></p>
 * <pre>
 * 用户主动取消订单后，需要异步回滚库存（加回 SKU 库存）。
 * 回滚不能放在 cancel() 事务内直接做，原因：
 *
 *   1. 超时取消和用户主动取消可能并发（用户点取消的瞬间订单正好超时），
 *      两个路径都要回滚库存，如果各回滚一次 → 库存虚增 ❌
 *
 *   2. 所以统一设计：取消 → 改状态（事务）→ 发消息到 order.dead.queue
 *      → OrderTimeoutConsumer 消费 → 用 Redis 标记键幂等回滚库存（只回滚一次）
 *
 * 事件在事务提交后（AFTER_COMMIT）触发发送 MQ 消息，
 * 保证 Consumer 收到消息时订单的"已取消"状态已落库。
 * </pre>
 */
@Getter
@AllArgsConstructor
public class OrderCancelledEvent {

    /** 订单 ID（用于回滚库存时查询明细） */
    private final Long orderId;
}
