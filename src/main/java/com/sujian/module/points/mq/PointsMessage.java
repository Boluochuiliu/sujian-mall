package com.sujian.module.points.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 积分发放消息体
 *
 * <p><b>用途：</b></p>
 * 订单支付成功后，OrderEventListener 发送此消息到 points.queue，
 * PointsConsumer 消费后异步发放积分。
 *
 * <p><b>为什么积分发放要走 MQ 异步？</b></p>
 * <pre>
 * 支付接口要快速响应（用户在等支付结果），
 * 积分发放是"锦上添花"（不影响支付成败），
 * 放 MQ 异步执行可以：
 *   1. 支付响应更快（不等待积分写入）
 *   2. 削峰：高并发支付时积分任务排队处理
 *   3. 解耦：订单模块不需要知道积分怎么发
 * </pre>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PointsMessage {

    /** 用户 ID */
    private Long userId;

    /** 实付金额（积分 = floor(payAmount)，向下取整） */
    private BigDecimal payAmount;

    /** 订单 ID（用于流水幂等：source_id） */
    private Long orderId;
}
