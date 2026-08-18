package com.sujian.module.order.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 订单延迟消息体
 *
 * <p><b>用途：</b></p>
 * 订单创建成功后，发送此消息到 order.delay.queue（TTL 30 分钟）。
 * 30 分钟后消息成为死信，路由到 order.dead.queue，
 * 由 OrderTimeoutConsumer 消费，检查订单是否超时未支付。
 *
 * <p><b>为什么用 @NoArgsConstructor + @AllArgsConstructor？</b></p>
 * <pre>
 * 1. @NoArgsConstructor：Jackson 反序列化 JSON 时必须有无参构造
 * 2. @AllArgsConstructor：方便构造（new OrderDelayMessage(orderId, orderNo)）
 * </pre>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OrderDelayMessage {

    /** 订单 ID */
    private Long orderId;

    /** 订单号 */
    private String orderNo;
}
