package com.sujian.module.seckill.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 秒杀订单 MQ 消息体
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本消息体是秒杀抢购链路中"Lua 脚本扣库存成功"与"异步建单 Consumer"之间的数据载体。
 *
 * 完整流程回顾：
 *   1. 用户点击抢购 → Redisson 限流检查
 *   2. Lua 脚本原子扣库存（DECR）+ 标记已购（SADD）→ 返回 1
 *   3. Service 层将本消息序列化后发送到 seckill.order.queue
 *   4. SeckillOrderConsumer 从队列取出消息，异步执行建单逻辑：
 *      a. INSERT seckill_order (status=0)
 *      b. 查 Sku 拿 spuId/名称快照
 *      c. INSERT orders + order_item
 *      d. UPDATE seckill_order SET order_id=?, status=1
 *      e. 发延迟消息（30分钟后超时取消）
 *
 * ⚠️ 为什么需要这个消息类？
 *   普通订单：下单 → 同步写 orders 表 → 发延迟 MQ
 *   秒杀订单：Lua 在 Redis 里 → 无法直接写 DB → 必须通过 MQ 把数据传给 Consumer
 *   消息体就是"告诉 Consumer 要建哪张订单"的凭证。
 * </pre>
 *
 * <p><b>⚠️ 为什么用 @NoArgsConstructor + @AllArgsConstructor？</b></p>
 * <pre>
 * 1. @NoArgsConstructor：Jackson 反序列化 JSON 时必须有无参构造，
 *    RabbitMQ 收到消息后会把 JSON 转为 Java 对象，缺少无参构造会抛异常。
 * 2. @AllArgsConstructor：Service 层发送消息时方便构造（new SeckillOrderMessage(...)）。
 *
 * 类比：与 OrderDelayMessage 保持完全一致的写法。
 * </pre>
 *
 * <p><b>字段说明：</b></p>
 * <table border="1">
 *   <tr><th>字段</th><th>类型</th><th>来源</th><th>用途</th></tr>
 *   <tr><td>activityId</td><td>Long</td><td>Lua 脚本 ARGV / Service 参数</td><td>定位秒杀活动，回滚时用</td></tr>
 *   <tr><td>userId</td><td>Long</td><td>UserContext.get()</td><td>关联抢购用户，防重唯一键</td></tr>
 *   <tr><td>skuId</td><td>Long</td><td>Lua 脚本 KEY / Service 参数</td><td>查 SKU 信息，建订单明细</td></tr>
 *   <tr><td>seckillPrice</td><td>BigDecimal</td><td>SeckillActivity.seckill_price</td><td>订单金额快照，不用实时查</td></tr>
 * </table>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SeckillOrderMessage {

    /**
     * 秒杀活动 ID（对应 seckill_activity.id）
     *
     * <p><b>💡 为什么需要 activityId？</b></p>
     * <pre>
     * Consumer 建单完成后需要发延迟消息，延迟消息里要带 orderId。
     * 但当订单超时取消时（OrderTimeoutConsumer），
     * 需要通过 activityId 回滚 Redis 秒杀库存：
     *   INCR seckill:stock:{activityId}
     *   UPDATE seckill_activity SET available_stock = available_stock + 1
     *   UPDATE seckill_order SET status = 2 WHERE order_id = ? AND status = 1
     *
     * 所以 activityId 必须伴随消息一起传递，不能等 Consumer 建完单后再查。
     * </pre>
     */
    private Long activityId;

    /**
     * 抢购用户 ID（对应 user.id）
     *
     * <p><b>💡 数据来源：</b></p>
     * <pre>
     * 由 Service 层从 UserContext.get() 获取当前登录用户的 ID，
     * 写入消息体后发送到 MQ。
     *
     * ⚠️ 注意：不能在 Consumer 里调用 UserContext.get()！
     * MQ 消费是异步线程，UserContext（ThreadLocal）不在消费线程里设置，
     * 调用会返回 null，导致订单关联到错误用户。
     * 必须从生产者的请求线程里把 userId 固化到消息体中。
     * </pre>
     */
    private Long userId;

    /**
     * 秒杀的 SKU ID（对应 sku.id）
     *
     * <p><b>💡 为什么只传 skuId 而不是完整 Sku 对象？</b></p>
     * <pre>
     * 1. 消息体积要小：只传 ID，Consumer 按需查 DB，避免重复传输冗余字段
     * 2. 数据一致性：SKU 的价格/库存可能随时变化，消息里只存 ID，
     *    Consumer 建单时再查当前 SKU，保证拿到的是最新数据（秒杀价除外，秒杀价已快照）
     * 3. 类比 OrderDelayMessage：也只传 orderId/orderNo，不传完整 Order 对象
     * </pre>
     */
    private Long skuId;

    /**
     * 秒杀价格（快照，来自 seckill_activity.seckill_price）
     *
     * <p><b>⚠️ 为什么要把价格快照放进消息体？</b></p>
     * <pre>
     * 秒杀价是活动级别的固定价格，与普通 SKU 的原价不同。
     * 建单时用的是 seckillPrice 而不是 sku.price，因为：
     *   1. 用户抢到的价格是活动承诺的秒杀价，不能因为 SKU 后来改价而变
     *   2. 防止恶意用户篡改活动价格（服务端写入消息时已校验）
     *   3. 消息体是"不可变的承诺"，Producer 写入时已固化，Consumer 原样使用
     *
     * <b>💡 金额用 BigDecimal 的原因：</b>
     * double 存在精度问题（0.1 + 0.2 ≠ 0.3），金融金额一律用 BigDecimal。
     * Jackson 序列化/反序列化 BigDecimal 时保持精度，不会丢失小数位。
     * </pre>
     */
    private BigDecimal seckillPrice;
}
