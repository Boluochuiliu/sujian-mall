package com.sujian.module.order.listener;

import com.sujian.module.cart.service.CartService;
import com.sujian.module.order.event.OrderCancelledEvent;
import com.sujian.module.order.event.OrderCreatedEvent;
import com.sujian.module.order.event.OrderPaidEvent;
import com.sujian.module.order.mq.OrderDelayProducer;
import com.sujian.module.points.mq.PointsMessage;
import com.sujian.module.points.mq.PointsProducer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 订单事件监听器
 *
 * <p><b>为什么用 @TransactionalEventListener 而不是直接在 createOrder 里做？</b></p>
 * <pre>
 * createOrder 是事务方法，里面做两件"收尾"工作有风险：
 *
 * ❌ 在事务内发送 MQ 消息：
 *    MQ 消息发出后，如果 DB 事务还没提交，
 *    Consumer 立刻消费消息去查订单 → 查不到 → 误判订单不存在 ❌
 *
 * ❌ 在事务内清空购物车：
 *    清空购物车后，如果事务回滚（比如库存不足），
 *    订单没建成，但购物车已经被清了 → 用户丢失购物车 ❌
 *
 * ✅ @TransactionalEventListener(phase = AFTER_COMMIT)：
 *    事务【提交成功后】才执行这两个收尾动作：
 *    - 事务提交 → 订单数据一定已落库 → Consumer 能查到订单 ✅
 *    - 事务提交 → 订单一定成功 → 清购物车安全 ✅
 *    事务回滚 → 监听器不执行 → 购物车保留 ✅
 * </pre>
 *
 * <p><b>⚠️ 常见坑（self-invocation）：</b></p>
 * 事件必须在 createOrder 内通过 ApplicationEventPublisher.publishEvent() 发布，
 * 不能在本类内部自己调用自己（Spring AOP 代理不会拦截内部调用）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderEventListener {

    private final OrderDelayProducer orderDelayProducer;
    private final CartService cartService;
    // P5: 积分发放 Producer（支付成功后由 AFTER_COMMIT 触发）
    private final PointsProducer pointsProducer;

    /**
     * 订单创建成功后（事务提交后）执行收尾动作
     *
     * <p><b>phase = AFTER_COMMIT 的含义：</b></p>
     * 只有事务【成功提交】后才触发本方法。
     * 事务回滚（如库存不足）时不会触发，购物车得以保留。
     *
     * <p><b>⚠️ 为什么这里不加 @Async？</b></p>
     * 加 @Async 可以异步执行（不阻塞下单响应），
     * 但 @Async 会在新线程执行，UserContext（ThreadLocal）不会自动传递。
     * 本项目收尾动作不依赖 UserContext（事件里已携带 userId），
     * 且为了教学简单，先同步执行（消息发送很快，毫秒级）。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderCreated(OrderCreatedEvent event) {
        // 1. 发送延迟消息：30 分钟后自动检测订单是否超时未支付
        orderDelayProducer.sendDelayMessage(event.getOrderId(), event.getOrderNo());

        // 2. 清空购物车（订单已成功创建，购物车不再需要）
        cartService.clear(event.getUserId());

        log.info("[订单事件] 事务提交成功，已发送延迟消息并清空购物车 orderNo={}", event.getOrderNo());
    }

    /**
     * 订单取消成功后（事务提交后）发送 MQ 消息
     *
     * <p><b>为什么不在 cancel() 事务内直接发？</b></p>
     * 与创建订单同理：消息先到 Consumer，Consumer 查订单状态
     * 可能读到"未取消"的旧状态 → 误判。AFTER_COMMIT 保证状态已落库。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderCancelled(OrderCancelledEvent event) {
        orderDelayProducer.sendCancelMessage(event.getOrderId(), null);
        log.info("[订单事件] 事务提交成功，已发送取消消息 orderId={}", event.getOrderId());
    }

    /**
     * 订单支付成功后（事务提交后）发送积分发放 MQ 消息
     *
     * <p><b>💡 为什么用 AFTER_COMMIT？</b></p>
     * <pre>
     * pay() 是事务方法，在事务内发送 MQ 会导致：
     *   Consumer 收到消息 → 查 DB 用户余额 → 事务尚未提交 → 余额还未更新 → 查到旧值 ❌
     *
     * AFTER_COMMIT 保证：
     *   事务已提交 → orders.status=1 已落库 → 才发送 MQ ✅
     *   即使事务回滚，监听器不执行，不会误发积分消息 ✅
     * </pre>
     *
     * <p><b>⚠️ 注意：这里调用 pointsProducer.sendMessage()，而不是直接调 rabbitTemplate：</b></p>
     * <pre>
     * 解耦设计：OrderEventListener 只负责"事件响应"，实际发 MQ 逻辑封装在 PointsProducer 中，
     * 便于后续扩展（如加重试、加日志、换 MQ 实现）。
     *
     * PointsMessage 的 userId/pointsAmount/orderId 全部来自事件参数，
     * 不依赖 UserContext（Consumer 异步线程无 UserContext），保证正确性。
     * </pre>
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderPaid(OrderPaidEvent event) {
        // ⚠️ 必须用 event.getUserId()/getPayAmount()/getOrderId()，不能调 UserContext.get()！
        //   Consumer 异步线程没有 UserContext（ThreadLocal），
        //   所以所有数据必须显式通过事件参数传递。
        pointsProducer.sendMessage(event.getUserId(), event.getPayAmount(), event.getOrderId());
        log.info("[订单事件] 事务提交成功，已发送积分发放 MQ userId={}, orderId={}",
                event.getUserId(), event.getOrderId());
    }
}
