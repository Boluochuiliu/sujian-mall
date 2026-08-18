package com.sujian.common.constant;

/**
 * MQ（消息队列）队列名称常量
 *
 * <p><b>什么是 MQ？</b></p>
 * <pre>
 * MQ（Message Queue，消息队列）是一种"生产者-消费者"模式的消息通信机制。
 *
 * 简单理解：
 *   生产者（Producer）→ 把消息放入队列 → 消费者（Consumer）→ 从队列取出消息处理
 *
 * 为什么要用 MQ？
 *   1. 异步：发送消息后立即返回，不需要等消息处理完成
 *   2. 削峰：高并发请求先进队列，消费者慢慢处理，避免系统崩溃
 *   3. 解耦：生产者和消费者不需要互相知道，只需要约定队列名和消息格式
 *
 * 本项目使用 RabbitMQ，它的特点是：
 *   - 支持多种交换机类型（Direct、Topic、Fanout）
 *   - 支持死信队列（消息过期后路由到另一个队列）
 *   - 支持消息确认（消费成功后才删除消息）
 * </pre>
 *
 * <p><b>本项目中的队列设计：</b></p>
 * <table border="1">
 *   <tr>
 *     <th>队列名</th>
 *     <th>用途</th>
 *     <th>实现方式</th>
 *   </tr>
 *   <tr>
 *     <td>seckill.order.queue</td>
 *     <td>秒杀订单异步创建</td>
 *     <td>普通队列，直接消费</td>
 *   </tr>
 *   <tr>
 *     <td>order.delay.queue</td>
 *     <td>订单超时延迟通知</td>
 *     <td>TTL 30分钟后死信到 order.dead.queue</td>
 *   </tr>
 *   <tr>
 *     <td>order.dead.queue</td>
 *     <td>订单超时取消 + 库存回滚</td>
 *     <td>接收死信，统一处理取消逻辑</td>
 *   </tr>
 *   <tr>
 *     <td>points.queue</td>
 *     <td>积分发放</td>
 *     <td>订单支付后异步发放积分</td>
 *   </tr>
 *   <tr>
 *     <td>es.sync.queue</td>
 *     <td>ES 同步</td>
 *     <td>商品变更时异步更新 ES 索引</td>
 *   </tr>
 *   <tr>
 *     <td>coupon.flash.queue</td>
 *     <td>优惠券抢券</td>
 *     <td>抢券成功后异步写库</td>
 *   </tr>
 *   <tr>
 *     <td>member.upgrade.queue</td>
 *     <td>会员升级</td>
 *     <td>订单支付后异步判断是否升级</td>
 *   </tr>
 * </table>
 *
 * <p><b>为什么用常量接口而不是直接写字符串？</b></p>
 * <pre>
 * 错误做法：
 *   rabbitTemplate.convertAndSend("seckill.order.queue", message);
 *
 * 正确做法：
 *   rabbitTemplate.convertAndSend(MQConstants.SECKILL_ORDER_QUEUE, message);
 *
 * 原因：
 *   1. 避免拼写错误（"seckill.order.queu" vs "seckill.order.queue"）
 *   2. 统一维护，如果队列名需要修改，只改一处
 *   3. IDE 可以提供自动补全和跳转
 * </pre>
 */
public interface MQConstants {
    /** 秒杀订单异步创建队列 */
    String SECKILL_ORDER_QUEUE  = "seckill.order.queue";

    /** 订单超时延迟队列（TTL 30分钟后消息成为死信，路由到 order.dead.queue） */
    String ORDER_DELAY_QUEUE    = "order.delay.queue";

    /** 订单超时/取消死信消费队列（统一处理订单取消和库存回滚） */
    String ORDER_DEAD_QUEUE     = "order.dead.queue";

    /** 积分发放队列（订单支付成功后，异步发放积分） */
    String POINTS_QUEUE         = "points.queue";

    /** 商品 ES 同步队列（商品变更时，异步同步到 Elasticsearch） */
    String ES_SYNC_QUEUE        = "es.sync.queue";

    /** 优惠券限量抢队列（抢券成功后，异步写库） */
    String COUPON_FLASH_QUEUE   = "coupon.flash.queue";

    /** 会员等级升级队列（订单支付成功后，异步判断是否需要升级） */
    String MEMBER_UPGRADE_QUEUE = "member.upgrade.queue";
}
