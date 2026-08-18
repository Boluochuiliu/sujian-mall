package com.sujian.module.order.service;

import com.sujian.module.order.dto.OrderCreateRequest;
import com.sujian.module.order.dto.OrderDTO;

/**
 * 订单服务接口（P2 核心模块）
 *
 * <p><b>订单模块的核心难点：</b></p>
 * <pre>
 * 1. 事务边界：订单 + 明细 + 扣库存必须在一个事务里（要么全成功要么全回滚）
 * 2. 并发安全：多个用户同时买同一 SKU 不能超卖（乐观锁扣库存）
 * 3. 幂等性：重复提交/取消不能产生脏数据
 * 4. 超时处理：30 分钟未支付自动取消（MQ 延迟队列）
 * </pre>
 *
 * <p><b>订单状态流转：</b></p>
 * <pre>
 * 0(待付款) → 1(已付款) → 2(已发货) → 3(已完成)
 *      ↘ 超时/取消 → 4(已取消)
 * </pre>
 */
public interface OrderService {

    /**
     * 创建订单（核心方法）
     *
     * <p><b>执行流程（事务内）：</b></p>
     * <ol>
     *   <li>读取 Redis 购物车（或立即购买商品）</li>
     *   <li>校验并使用优惠券（乐观锁防重复使用）</li>
     *   <li>计算金额（会员折扣 + 优惠券 + 积分抵现）</li>
     *   <li>插入订单主表（status=0，expire_time=now+30min）</li>
     *   <li>插入订单明细（商品快照）</li>
     *   <li>乐观锁扣库存（最后执行，失败则整体回滚）</li>
     * </ol>
     *
     * <p><b>事务提交后（@TransactionalEventListener）：</b></p>
     * <ol>
     *   <li>清空购物车</li>
     *   <li>发送延迟消息到 order.delay.queue（30 分钟超时检测）</li>
     * </ol>
     *
     * @param userId  用户 ID（从 UserContext 获取）
     * @param request 创建请求（优惠券/积分/立即购买）
     * @return 订单信息
     */
    OrderDTO createOrder(Long userId, OrderCreateRequest request);

    /**
     * 订单支付
     *
     * <p><b>支付是模拟的：</b></p>
     * 真实项目会对接微信/支付宝，支付回调后更新订单状态。
     * 本项目直接调用支付接口模拟支付成功（教学简化）。
     *
     * <p><b>为什么用乐观锁条件 status=0？</b></p>
     * 防止重复支付：两个请求同时进来，只有一个能 UPDATE 成功。
     *
     * @param userId  用户 ID
     * @param orderNo 订单号
     */
    void pay(Long userId, String orderNo);

    /**
     * 取消订单（用户主动取消）
     *
     * <p><b>取消路径：</b></p>
     * <pre>
     * Controller → Service（乐观锁改状态为已取消）
     *   → 发送消息到 order.dead.queue
     *   → OrderTimeoutConsumer 消费：幂等回滚库存
     * </pre>
     *
     * @param userId  用户 ID
     * @param orderNo 订单号
     * @param reason  取消原因（可选）
     */
    void cancel(Long userId, String orderNo, String reason);

    /**
     * 查询订单详情
     *
     * @param userId  用户 ID
     * @param orderNo 订单号
     * @return 订单详情（含明细）
     */
    OrderDTO getDetail(Long userId, String orderNo);
}
