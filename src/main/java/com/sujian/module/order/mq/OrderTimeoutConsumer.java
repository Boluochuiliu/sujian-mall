package com.sujian.module.order.mq;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sujian.common.constant.MQConstants;
import com.sujian.common.constant.RedisKey;
import com.sujian.module.order.entity.Order;
import com.sujian.module.order.entity.OrderItem;
import com.sujian.module.order.mapper.OrderItemMapper;
import com.sujian.module.order.mapper.OrderMapper;
import com.sujian.module.product.mapper.SkuMapper;
import com.sujian.module.seckill.entity.SeckillOrder;
import com.sujian.module.seckill.mapper.SeckillActivityMapper;
import com.sujian.module.seckill.mapper.SeckillOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * 订单超时/取消消费者（监听 order.dead.queue）
 *
 * <p><b>消息从哪来？</b></p>
 * <pre>
 * 路径1（超时自动取消）：
 *   下单 → 发延迟消息到 order.delay.queue（TTL 30分钟）
 *        → 30分钟后消息过期 → 死信路由到 order.dead.queue
 *        → 本 Consumer 消费：检查订单 → 未支付则取消 → 回滚库存
 *
 * 路径2（用户主动取消，P2 简化版）：
 *   用户取消 → OrderService.cancel() 改状态
 *        → （P2 简化：库存回滚直接在这里做，或通过 MQ）
 * </pre>
 *
 * <p><b>⚠️ 幂等性为什么至关重要？</b></p>
 * <pre>
 * 场景：用户 A 的订单 30 分钟超时了，恰好用户 A 也在 30:00 这一刻点取消。
 *   → 超时取消 + 用户取消并发执行，两个线程都可能去回滚库存
 *   → 如果都成功，库存被回滚两次 → 库存虚增 ❌
 *
 * 解决：Redis 标记键 order:rollback:{orderId}
 *   SETNX order:rollback:1001 1 EX 86400
 *   - 第一个线程 SETNX 成功（返回 1）→ 执行回滚
 *   - 第二个线程 SETNX 失败（返回 0）→ 说明已回滚过，直接跳过
 * </pre>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderTimeoutConsumer {

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SkuMapper skuMapper;
    private final StringRedisTemplate stringRedisTemplate;
    // P3 秒杀模块：注入秒杀相关 Mapper，用于超时取消时回滚秒杀库存
    private final SeckillOrderMapper seckillOrderMapper;
    private final SeckillActivityMapper seckillActivityMapper;

    /**
     * 消费死信消息（订单超时未支付 → 自动取消 + 回滚库存）
     *
     * <p><b>为什么 Consumer 不加 @Transactional？</b></p>
     * <pre>
     * MQ 消费失败会自动重投（默认无限重试）。
     * 如果加事务，消息处理到一半失败 → 事务回滚 → 消息重投 → 重新执行。
     * 但"回滚库存"是幂等操作（有标记键防重），
     * 单条 SQL 原子执行，不需要事务包裹，失败靠 MQ 重试兜底。
     * </pre>
     */
    @RabbitListener(queues = MQConstants.ORDER_DEAD_QUEUE)
    public void onTimeout(OrderDelayMessage message) {
        Long orderId = message.getOrderId();
        log.info("[订单超时] 收到死信消息 orderId={}, orderNo={}", orderId, message.getOrderNo());

        // 1. 查询订单
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            log.warn("[订单超时] 订单不存在，跳过 orderId={}", orderId);
            return;
        }

        // 2. 幂等检查：订单状态
        //    - status=0（待付款）：超时未支付 → 改为已取消
        //    - status=4（已取消）：已被主动取消，无需再改状态（只回滚库存）
        //    - status=1/2/3（已付款/已发货/已完成）：不处理
        if (order.getStatus() == 1 || order.getStatus() == 2 || order.getStatus() == 3) {
            log.info("[订单超时] 订单已支付/发货/完成，无需取消 orderNo={}", order.getOrderNo());
            return;
        }

        if (order.getStatus() == 0) {
            // 待付款 → 超时取消（乐观锁，防止与用户主动取消并发冲突）
            int rows = orderMapper.updateTimeoutCancel(orderId);
            if (rows == 0) {
                log.info("[订单超时] 订单状态已变（可能被用户取消），跳过取消 orderId={}", orderId);
                return;
            }
            log.info("[订单超时] 订单已超时取消 orderNo={}", order.getOrderNo());
        }

        // 3. 幂等回滚库存（核心！）
        rollbackStock(orderId);
    }

    /**
     * 回滚库存（带幂等标记）
     *
     * <p><b>流程：</b></p>
     * <ol>
     *   <li>SETNX order:rollback:{orderId} 1 EX 86400</li>
     *   <li>SETNX 成功 → 首次回滚 → 查询明细 → 逐个加回库存</li>
     *   <li>SETNX 失败 → 已回滚过 → 跳过（防重复回滚）</li>
     * </ol>
     *
     * <p><b>💡 为什么标记键的 TTL 是 24 小时？</b></p>
     * 只要比"订单生命周期"长即可。订单最长存活时间是
     * 超时 30 分钟 + 已付款后发货/完成周期（几天），
     * 24 小时足够覆盖所有回滚场景。
     */
    private void rollbackStock(Long orderId) {
        String rollbackKey = RedisKey.ORDER_ROLLBACK_PREFIX + orderId;

        // SETNX：只有 key 不存在时才能设置成功（返回 true）
        Boolean first = stringRedisTemplate.opsForValue()
                .setIfAbsent(rollbackKey, "1", Duration.ofHours(24));

        if (Boolean.FALSE.equals(first)) {
            log.info("[库存回滚] 订单已回滚过，跳过 orderId={}", orderId);
            return;
        }

        // ⚠️ P3 秒杀模块：检查是否为本系统的秒杀订单，若是则额外回滚秒杀库存
        // 普通订单和秒杀订单共用 order.dead.queue，这里需要区分处理：
        //   - 普通订单：只回滚 sku.stock（已在下面循环中处理）
        //   - 秒杀订单：额外 INCR Redis 秒杀库存 + UPDATE DB available_stock + UPDATE seckill_order status
        SeckillOrder seckillOrder = seckillOrderMapper.selectByOrderId(orderId);
        if (seckillOrder != null) {
            Long activityId = seckillOrder.getActivityId();
            // INCR Redis 秒杀库存（把 Lua 扣掉的库存加回来）
            Long stockAfterIncr = stringRedisTemplate.opsForValue().increment(
                    RedisKey.SECKILL_STOCK_PREFIX + activityId);
            log.info("[秒杀库存回滚] INCR seckill:stock:{} → {}", activityId, stockAfterIncr);
            // UPDATE DB available_stock（兜底，与 Redis 保持一致）
            seckillActivityMapper.increaseAvailableStock(activityId);
            log.info("[秒杀库存回滚] UPDATE seckill_activity available_stock+1 activityId={}", activityId);
            // UPDATE seckill_order status=2（只有 status=1 才能取消，防止重复取消）
            int rows = seckillOrderMapper.updateStatusByOrderId(orderId);
            log.info("[秒杀库存回滚] UPDATE seckill_order status=2 orderId={} rows={}", orderId, rows);
        }

        // 查询订单明细，逐个加回库存（普通订单 + 秒杀订单都走这条路径）
        List<OrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<OrderItem>().eq(OrderItem::getOrderId, orderId));

        for (OrderItem item : items) {
            skuMapper.restoreStock(item.getSkuId(), item.getQuantity());
            log.info("[库存回滚] skuId={} 回滚 {} 件", item.getSkuId(), item.getQuantity());
        }
    }
}
