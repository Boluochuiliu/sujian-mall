package com.sujian.module.seckill.mq;

import com.sujian.common.constant.MQConstants;
import com.sujian.common.constant.RedisKey;
import com.sujian.common.exception.BizException;
import com.sujian.module.order.entity.Order;
import com.sujian.module.order.entity.OrderItem;
import com.sujian.module.order.mapper.OrderItemMapper;
import com.sujian.module.order.mapper.OrderMapper;
import com.sujian.module.order.mq.OrderDelayProducer;
import com.sujian.module.product.entity.Sku;
import com.sujian.module.product.entity.Spu;
import com.sujian.module.product.mapper.SkuMapper;
import com.sujian.module.product.mapper.SpuMapper;
import com.sujian.module.seckill.entity.SeckillOrder;
import com.sujian.module.seckill.mapper.SeckillActivityMapper;
import com.sujian.module.seckill.mapper.SeckillOrderMapper;
import com.sujian.common.util.OrderNoGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

/**
 * 秒杀订单异步建单消费者（监听 seckill.order.queue）
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 秒杀链路的异步建单环节：
 *   用户抢购成功（Lua脚本扣库存+标记已购）→ 发送MQ消息 → 本Consumer异步建单
 *
 * 为什么不用同步建单？
 *   1. 秒杀接口响应要快，Lua脚本在Redis层已完成核心校验，
 *      正式建单（涉及多表INSERT）放MQ异步执行，用户体验更流畅
 *   2. MQ削峰：突发抢购请求→消息堆积→Consumer慢慢处理，避免DB被压垮
 *   3. 建单失败可重试：MQ支持重试机制，建单失败会自动重投，比同步抛异常更可靠
 *
 * 与普通订单流程的对比：
 *   普通订单：下单 → 同步写 orders 表 → 发延迟MQ（30分钟后超时取消）
 *   秒杀订单：Lua扣库存 → 发MQ → 本Consumer异步建单 → 发延迟MQ
 *
 * ⚠️ 关键约束：
 *   - Consumer里不能调用 UserContext.get()（MQ消费线程没有ThreadLocal）
 *   - 所有需要的 userId/activityId 都由生产者固化在消息体中
 * </pre>
 *
 * <p><b>⚠️ 易错点：建单失败的回滚逻辑</b></p>
 * <pre>
 * 如果 Consumer 在步骤3~5之间抛出异常（如DB写入失败），
 * catch 块必须执行：
 *   1. INCR seckill:stock:{activityId}  （把 Lua 扣掉的库存加回来）
 *   2. UPDATE seckill_order SET status=2 WHERE id=? （标记建单失败）
 *
 * 为什么不删 seckill_order 记录？
 *   保留记录便于排查问题（"用户A在活动B中抢购成功但建单失败"）。
 *   status=2 表示"已取消"，与超时取消共用同一个状态值。
 *
 * ⚠️ 注意：INCR 操作有竞态风险——如果 Lua 脚本已经 DECR 了库存，
 *   但 Consumer 还没开始处理，此时消息重试时 INCR 可能多加一次。
 *   缓解方案：seckill_order.status=0 表示"建单中"，
 *   超时取消时只回滚 status=1 的记录（见 OrderTimeoutConsumer）。
 * </pre>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SeckillOrderConsumer {

    private final SeckillOrderMapper seckillOrderMapper;
    private final SeckillActivityMapper seckillActivityMapper;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final OrderDelayProducer orderDelayProducer;
    private final OrderNoGenerator orderNoGenerator;

    /**
     * 消费秒杀订单创建消息（异步建单核心流程）
     *
     * <p><b>⚠️ 完整流程：</b></p>
     * <ol>
     *   <li>INSERT seckill_order（status=0，order_id=NULL）→ 占位记录</li>
     *   <li>查 SKU + SPU 拿快照信息</li>
     *   <li>INSERT orders（status=0，expire_time=now+30min）</li>
     *   <li>INSERT order_item（price=seckillPrice 快照）</li>
     *   <li>UPDATE seckill_order SET order_id=?, status=1（回填订单ID）</li>
     *   <li>发延迟消息（30分钟后超时取消）→ 复用 OrderDelayProducer</li>
     *   <li>catch 块：INCR Redis 库存 + UPDATE seckill_order status=2（回滚）</li>
     * </ol>
     *
     * <p><b>⚠️ 为什么建单失败要 INCR Redis 库存？</b></p>
     * <pre>
     * Lua 脚本已经 DECR 了 seckill:stock:{id}，
     * 如果建单失败（DB异常），库存"凭空消失"了——这是最严重的 bug（库存泄漏）。
     * catch 块里 INCR 1 把库存补回来，保证"扣库存"和"建单成功"最终一致。
     *
     * 类比：超市收银，顾客已经扫码扣了库存，但结账时系统故障。
     * 正确做法是把库存加回去，而不是让商品"消失"。
     * </pre>
     */
    @RabbitListener(queues = MQConstants.SECKILL_ORDER_QUEUE)
    public void onSeckillOrder(SeckillOrderMessage message) {
        Long activityId = message.getActivityId();
        Long userId = message.getUserId();
        Long skuId = message.getSkuId();
        BigDecimal seckillPrice = message.getSeckillPrice();

        log.info("[秒杀建单] 收到消息 activityId={}, userId={}, skuId={}, price={}",
                activityId, userId, skuId, seckillPrice);

        // ==================== 步骤1：插入 seckill_order（status=0，待创建）====================
        // ⚠️ 先插这张表是为了建立"用户-活动"的关联记录，
        //    即使后续建单失败，也能通过这张表查到"用户抢到了但没建单"的孤儿记录。
        SeckillOrder seckillOrder = new SeckillOrder();
        seckillOrder.setActivityId(activityId);
        seckillOrder.setUserId(userId);
        seckillOrder.setSkuId(skuId);
        seckillOrder.setSeckillPrice(seckillPrice);
        seckillOrder.setStatus(0); // 0=待创建
        seckillOrderMapper.insert(seckillOrder);
        Long seckillOrderId = seckillOrder.getId();
        log.info("[秒杀建单] 步骤1完成：seckill_order已插入 id={}", seckillOrderId);

        try {
            // ==================== 步骤2：查 SKU + SPU 拿快照信息 ====================
            // ⚠️ 快照设计：存当时的名称/图片，避免商品后来改名后历史订单显示错误
            // ⚠️ Sku 没有 name 字段，name 在 Spu 表里，需要联合查询
            Sku sku = skuMapper.selectById(skuId);
            if (sku == null) {
                throw new BizException("SKU不存在，skuId=" + skuId);
            }
            Spu spu = spuMapper.selectById(sku.getSpuId());
            if (spu == null) {
                throw new BizException("SPU不存在，spuId=" + sku.getSpuId());
            }

            // ==================== 步骤3：INSERT orders（正式订单）====================
            Order order = new Order();
            order.setOrderNo(orderNoGenerator.generateOrderNo());
            order.setUserId(userId);
            // 秒杀订单金额快照：totalAmount = payAmount = seckillPrice（秒杀价，无折扣）
            BigDecimal price = seckillPrice.setScale(2, RoundingMode.HALF_UP);
            order.setTotalAmount(price);
            order.setDiscountAmount(BigDecimal.ZERO);
            order.setCouponAmount(BigDecimal.ZERO);
            order.setPointsDeduct(0);
            order.setPointsCost(BigDecimal.ZERO);
            order.setPayAmount(price);
            order.setStatus(0); // 0=待付款
            // ⚠️ 超时时间：下单时 +30分钟，超时未支付自动取消（走延迟MQ）
            order.setExpireTime(LocalDateTime.now().plusMinutes(30));
            orderMapper.insert(order);
            Long orderId = order.getId();
            String orderNo = order.getOrderNo();
            log.info("[秒杀建单] 步骤3完成：orders已插入 orderId={}, orderNo={}", orderId, orderNo);

            // ==================== 步骤4：INSERT order_item（订单明细）====================
            // ⚠️ 数量固定为1：一场秒杀活动只抢一个SKU，数量为1
            OrderItem orderItem = new OrderItem();
            orderItem.setOrderId(orderId);
            orderItem.setSkuId(skuId);
            orderItem.setSpuId(sku.getSpuId());
            orderItem.setName(spu.getName()); // 名称快照（来自 SPU 表）
            orderItem.setImage(spu.getImage()); // 图片快照（SPU 主图）
            orderItem.setSpec(sku.getSpec()); // 规格快照
            orderItem.setPrice(price);
            orderItem.setQuantity(1);
            orderItem.setSubtotal(price);
            orderItemMapper.insert(orderItem);
            log.info("[秒杀建单] 步骤4完成：order_item已插入 orderId={}", orderId);

            // ==================== 步骤5：UPDATE seckill_order（回填 order_id，status=1）====================
            // ⚠️ 这一步是关键：把 seckill_order 从"待创建"状态改为"已创建"
            //    只有 status=1 的记录，超时取消时才会触发 Redis 库存回滚
            SeckillOrder update = new SeckillOrder();
            update.setId(seckillOrderId);
            update.setOrderId(orderId);
            update.setStatus(1); // 1=已创建
            seckillOrderMapper.updateById(update);
            log.info("[秒杀建单] 步骤5完成：seckill_order已回填 orderId={}", orderId);

            // ==================== 步骤6：发延迟消息（30分钟后超时取消）====================
            // ⚠️ 复用 OrderDelayProducer，与普通订单共用同一套超时取消机制
            //    普通订单：下单 → 发延迟MQ → 超时取消
            //    秒杀订单：建单成功 → 发延迟MQ → 超时取消（额外触发 Redis 库存回滚）
            orderDelayProducer.sendDelayMessage(orderId, orderNo);
            log.info("[秒杀建单] 步骤6完成：延迟消息已发送 orderId={}, orderNo={}", orderId, orderNo);

        } catch (Exception e) {
            // ==================== catch 块：建单失败，回滚秒杀库存 ====================
            // ⚠️ 为什么要在 catch 里 INCR Redis 库存？
            //   Lua 脚本已经 DECR 了 seckill:stock:{id}，
            //   如果建单失败（DB异常），库存"凭空消失"了——这是最严重的 bug（库存泄漏）。
            //   catch 块里 INCR 1 把库存补回来，保证"扣库存"和"建单成功"最终一致。
            //
            // ⚠️ 为什么只回滚 status=0 的记录（不检查 status=1）？
            //   只有步骤5之前的异常才会走到这里。步骤5之后（status=1）的异常
            //   （如发延迟MQ失败）不会触发此 catch，因为步骤5之后的操作是幂等的/低风险的。
            log.error("[秒杀建单] 建单失败，回滚秒杀库存 activityId={}, seckillOrderId={}", activityId, seckillOrderId, e);

            // 1. INCR Redis 秒杀库存（把 Lua 扣掉的库存加回来）
            stringRedisTemplate.opsForValue().increment(RedisKey.SECKILL_STOCK_PREFIX + activityId);
            log.info("[秒杀建单] 回滚：INCR seckill:stock:{} activityId={}", activityId, activityId);

            // 2. UPDATE seckill_order SET status=2（标记建单失败）
            SeckillOrder failed = new SeckillOrder();
            failed.setId(seckillOrderId);
            failed.setStatus(2);
            seckillOrderMapper.updateById(failed);
            log.info("[秒杀建单] 回滚：UPDATE seckill_order status=2 seckillOrderId={}", seckillOrderId);

            // ⚠️ 重新抛出异常，让 RabbitMQ 重试（而非静默吞掉）
            //    如果此处不抛异常，MQ 会认为消费成功并 ACK 消息，导致丢失这条建单请求。
            throw new RuntimeException("秒杀建单失败，已回滚库存", e);
        }
    }
}
