package com.sujian.module.order.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sujian.common.constant.RedisKey;
import com.sujian.common.exception.BizException;
import com.sujian.common.util.OrderNoGenerator;
import com.sujian.module.cart.dto.CartItemVO;
import com.sujian.module.cart.service.CartService;
import com.sujian.module.member.entity.MemberLevelConfig;
import com.sujian.module.member.mapper.MemberLevelConfigMapper;
import com.sujian.module.order.dto.OrderCreateRequest;
import com.sujian.module.order.dto.OrderDTO;
import com.sujian.module.order.dto.OrderItemVO;
import com.sujian.module.order.entity.Order;
import com.sujian.module.order.entity.OrderItem;
import com.sujian.module.order.event.OrderCancelledEvent;
import com.sujian.module.order.event.OrderCreatedEvent;
import com.sujian.module.order.event.OrderPaidEvent;
import com.sujian.module.order.mapper.OrderItemMapper;
import com.sujian.module.order.mapper.OrderMapper;
import com.sujian.module.order.service.OrderService;
import com.sujian.module.points.cache.PointsBalanceCache;
import com.sujian.module.points.entity.PointsRecord;
import com.sujian.module.points.mapper.PointsRecordMapper;
import com.sujian.module.product.entity.Sku;
import com.sujian.module.product.entity.Spu;
import com.sujian.module.product.mapper.SkuMapper;
import com.sujian.module.product.mapper.SpuMapper;
import com.sujian.module.user.entity.User;
import com.sujian.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 订单服务实现（P2 核心模块）
 *
 * <p><b>订单创建是"高风险"操作，为什么？</b></p>
 * <pre>
 * 1. 涉及多表写入（orders + order_item + sku 扣库存）——必须一个事务
 * 2. 高并发下多用户抢同一 SKU —— 必须防超卖
 * 3. 失败必须完全回滚（不能出现"订单建了但没扣库存"或反过来）
 *
 * 事务边界设计（顺序很关键）：
 *   1. 插入订单主表
 *   2. 插入订单明细
 *   3. 乐观锁扣库存（最后一步！）
 *
 * 为什么扣库存放最后？
 *   如果订单写入失败（如优惠券异常），事务回滚，
 *   此时库存还没扣，不会出现"库存扣了但订单没建"的脏数据。
 * </pre>
 *
 * <p><b>金额计算公式（详见 docs/开发文档.md 8.1）：</b></p>
 * <pre>
 * totalAmount    = Σ(商品原价 × 数量)
 * discountAmount = Σ((原价 - 会员折扣价) × 数量)
 * couponAmount   = 优惠券减免（P4 实现，P2 传 null）
 * pointsCost     = 积分抵现（P5 实现，P2 传 0）
 * payAmount      = totalAmount - discountAmount - couponAmount - pointsCost
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;
    private final UserMapper userMapper;
    private final MemberLevelConfigMapper memberLevelConfigMapper;
    private final CartService cartService;
    private final OrderNoGenerator orderNoGenerator;
    /** Spring 事件发布器（用于事务提交后发 MQ + 清购物车） */
    private final ApplicationEventPublisher eventPublisher;
    // P5 积分体系依赖注入
    private final PointsRecordMapper pointsRecordMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final PointsBalanceCache pointsBalanceCache;

    /** 订单超时时间：30 分钟 */
    private static final int ORDER_TIMEOUT_MINUTES = 30;

    /**
     * 创建订单（事务方法）
     *
     * <p><b>执行流程：</b></p>
     * <ol>
     *   <li>读取购物车（或立即购买商品）</li>
     *   <li>查询用户会员等级，计算折扣价</li>
     *   <li>生成订单号，插入订单主表</li>
     *   <li>插入订单明细（快照）</li>
     *   <li>乐观锁扣库存（最后一步，失败整体回滚）</li>
     *   <li>发布 OrderCreatedEvent（事务提交后触发 MQ + 清购物车）</li>
     * </ol>
     *
     * <p><b>⚠️ 为什么用 rollbackFor = Exception.class？</b></p>
     * Spring 默认只回滚 RuntimeException，不回滚受检异常（Exception）。
     * 我们的 BizException 是 RuntimeException，会被回滚。
     * 但为了保险（防止未来有人抛受检异常导致事务不回滚），显式声明。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderDTO createOrder(Long userId, OrderCreateRequest request) {
        // ═══════════ 1. 读取购物车 ═══════════
        // 优先"立即购买"（直接传商品），否则从 Redis 购物车读取
        List<CartItemVO> cartItems;
        if (request.getItems() != null && !request.getItems().isEmpty()) {
            cartItems = buildItemsFromDirectBuy(request);
        } else {
            cartItems = cartService.list(userId);
        }
        if (cartItems.isEmpty()) {
            throw new BizException("购物车为空");
        }

        // ═══════════ 2. 会员折扣计算 ═══════════
        // 查询用户等级 → 查折扣率 → 计算每个商品折扣价
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException("用户不存在");
        }
        BigDecimal discountRate = getMemberDiscountRate(user.getLevelCode());

        // ═══════════ 3. 金额计算 ═══════════
        BigDecimal totalAmount = BigDecimal.ZERO;       // 商品原价总额
        BigDecimal discountAmount = BigDecimal.ZERO;   // 会员折扣减免

        // 预构建明细（先算价格，再入库）
        List<OrderItem> orderItems = new ArrayList<>();
        for (CartItemVO cartItem : cartItems) {
            BigDecimal originalPrice = cartItem.getPrice();            // 原价
            BigDecimal memberPrice = originalPrice.multiply(discountRate)  // 折扣价
                    .setScale(2, RoundingMode.HALF_UP);
            int quantity = cartItem.getQuantity();

            // 累加金额
            totalAmount = totalAmount.add(originalPrice.multiply(BigDecimal.valueOf(quantity)));
            discountAmount = discountAmount.add(
                    originalPrice.subtract(memberPrice).multiply(BigDecimal.valueOf(quantity)));

            // 组装明细（快照）
            OrderItem item = new OrderItem();
            item.setSkuId(cartItem.getSkuId());
            item.setSpuId(cartItem.getSpuId());
            item.setName(cartItem.getName());
            item.setImage(cartItem.getImage());
            item.setSpec(cartItem.getSpec());
            item.setPrice(memberPrice);                          // 明细存折扣价
            item.setQuantity(quantity);
            item.setSubtotal(memberPrice.multiply(BigDecimal.valueOf(quantity))
                    .setScale(2, RoundingMode.HALF_UP));
            orderItems.add(item);
        }
        totalAmount = totalAmount.setScale(2, RoundingMode.HALF_UP);
        discountAmount = discountAmount.setScale(2, RoundingMode.HALF_UP);

        // ═══════════ 4. 优惠券 + 积分（P4/P5） ═══════════
        // P4: couponId 非空时校验并使用优惠券（乐观锁防重复使用）——P4 模块提供
        BigDecimal couponAmount = BigDecimal.ZERO;
        // P5: 积分抵现（先只计算金额，实际扣减放在订单插入后，因为写流水需要 orderId）
        Integer pointsDeduct = request.getPointsDeduct() != null ? request.getPointsDeduct() : 0;
        BigDecimal pointsCost = BigDecimal.ZERO;
        if (pointsDeduct > 0) {
            // 查 DB 获取用户当前余额
            User currentUser = userMapper.selectById(userId);
            int pointsBalance = currentUser.getPointsBalance() != null ? currentUser.getPointsBalance() : 0;
            // 校验余额充足
            if (pointsBalance < pointsDeduct) {
                throw new BizException("积分余额不足，当前 " + pointsBalance + "，需要 " + pointsDeduct);
            }
            // 计算抵现金额：pointsDeduct / 100.0，HALF_UP 四舍五入保留两位小数
            pointsCost = new BigDecimal(pointsDeduct)
                    .divide(PointsRecord.POINTS_DEDUCT_DIVISOR, RoundingMode.HALF_UP)
                    .setScale(2, RoundingMode.HALF_UP);
            // 校验抵现上限：pointsCost <= (totalAmount - discountAmount - couponAmount) * 0.2
            BigDecimal maxPointsCost = totalAmount.subtract(discountAmount).subtract(couponAmount)
                    .multiply(PointsRecord.POINTS_DEDUCT_MAX_RATIO)
                    .setScale(2, RoundingMode.HALF_UP);
            if (pointsCost.compareTo(maxPointsCost) > 0) {
                throw new BizException("积分抵现金额超限，最多可抵 " + maxPointsCost + " 元");
            }
        }

        // ═══════════ 5. 插入订单主表 ═══════════
        Order order = new Order();
        order.setOrderNo(orderNoGenerator.generateOrderNo());
        order.setUserId(userId);
        order.setTotalAmount(totalAmount);
        order.setDiscountAmount(discountAmount);
        order.setCouponAmount(couponAmount);
        order.setPointsDeduct(pointsDeduct);
        order.setPointsCost(pointsCost);
        // 实付 = 原价 - 会员折扣 - 优惠券 - 积分
        order.setPayAmount(totalAmount.subtract(discountAmount)
                .subtract(couponAmount).subtract(pointsCost)
                .setScale(2, RoundingMode.HALF_UP));
        order.setStatus(0);  // 待付款
        order.setExpireTime(LocalDateTime.now().plusMinutes(ORDER_TIMEOUT_MINUTES));
        orderMapper.insert(order);  // insert 后 order.getId() 自动填充

        // ═══════════ 6. 插入订单明细 ═══════════
        for (OrderItem item : orderItems) {
            item.setOrderId(order.getId());
            orderItemMapper.insert(item);
        }

        // ═══════════ 7. 积分实际扣减（订单插入后，orderId 已可用） ═══════════
        if (pointsDeduct > 0) {
            // ⚠️ 原子扣减：WHERE points_balance >= pointsDeduct，防止并发超扣
            int updateRows = userMapper.update(null,
                    new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                            .eq(User::getId, userId)
                            .setSql("points_balance = points_balance - " + pointsDeduct)
                            .ge(User::getPointsBalance, pointsDeduct));
            if (updateRows == 0) {
                // 被其他请求抢先扣完，回滚本事务
                throw new BizException("积分余额不足，请刷新后重试");
            }
            // 写流水记录（幂等：source='order_deduct' + source_id=orderId）
            PointsRecord deductRecord = new PointsRecord();
            deductRecord.setUserId(userId);
            deductRecord.setChangeType(2);  // 2=减少
            deductRecord.setAmount(new BigDecimal(-pointsDeduct));
            deductRecord.setSource("order_deduct");
            deductRecord.setSourceId(order.getId());
            deductRecord.setCreatedAt(java.time.LocalDateTime.now());
            pointsRecordMapper.insert(deductRecord);
            // 清除余额缓存（下次查询穿透到 DB 获取最新值）
            pointsBalanceCache.clear(userId);
            log.info("[积分抵现] userId={}, pointsDeduct={}, pointsCost={}", userId, pointsDeduct, pointsCost);
        }

        // ═══════════ 8. 乐观锁扣库存（最后一步！） ═══════════
        for (CartItemVO cartItem : cartItems) {
            int rows = skuMapper.deductStock(cartItem.getSkuId(), cartItem.getQuantity());
            if (rows == 0) {
                // ⚠️ 库存不足：抛异常，整个事务回滚（订单+明细一起回滚）
                throw new BizException("商品库存不足: " + cartItem.getName());
            }
        }

        // ═══════════ 9. 发布事件（事务提交后执行 MQ + 清购物车） ═══════════
        eventPublisher.publishEvent(new OrderCreatedEvent(userId, order.getId(), order.getOrderNo()));

        log.info("[订单] 创建成功 orderNo={}, payAmount={}", order.getOrderNo(), order.getPayAmount());
        return toDTO(order, orderItems);
    }

    /**
     * 支付订单（模拟支付）
     *
     * <p><b>为什么用乐观锁条件 status=0？</b></p>
     * UPDATE ... WHERE order_no=? AND status=0
     * 两个支付请求同时进来，只有一个能 UPDATE 成功（另一个影响行数=0），
     * 防止重复支付。
     *
     * <p><b>⚠️ 支付后要做什么？</b></p>
     * P5 实现：
     *   1. 发送积分发放消息（points.queue）
     *   2. 发送会员升级消息（member.upgrade.queue）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void pay(Long userId, String orderNo) {
        // 先查订单（校验归属 + 状态）
        Order order = getOrderByNo(userId, orderNo);

        // 乐观锁更新：只有"待付款"状态才能支付成功
        int rows = orderMapper.updatePay(orderNo, LocalDateTime.now());
        if (rows == 0) {
            throw new BizException("订单状态已变化，无法支付");
        }

        // TODO P4: 发送积分发放 + 会员升级 MQ 消息
        // P5: 支付成功后发布事件，由 @TransactionalEventListener(AFTER_COMMIT) 触发积分发放
        eventPublisher.publishEvent(new OrderPaidEvent(userId, order.getPayAmount(), order.getId()));
        log.info("[订单] 支付成功 orderNo={}", orderNo);
    }

    /**
     * 取消订单（用户主动取消）
     *
     * <p><b>取消流程（统一走 MQ）：</b></p>
     * <pre>
     * 用户取消 → 乐观锁改状态为已取消
     *         → 发送消息到 order.dead.queue
     *         → OrderTimeoutConsumer 消费：幂等回滚库存
     *
     * 为什么库存回滚交给 MQ 而不是在这里直接做？
     *   因为"超时取消"和"主动取消"可能并发（用户取消的同时订单恰好超时），
     *   统一走 MQ 可以让两个路径共用同一个幂等回滚逻辑，
     *   用 Redis 标记键 order:rollback:{orderId} 保证只回滚一次。
     * </pre>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long userId, String orderNo, String reason) {
        Order order = getOrderByNo(userId, orderNo);

        // 乐观锁：只有"待付款/已付款"才能取消
        int rows = orderMapper.updateCancel(orderNo, reason);
        if (rows == 0) {
            throw new BizException("订单状态已变化，无法取消");
        }

        // 发布取消事件（事务提交后发送 MQ → Consumer 幂等回滚库存）
        eventPublisher.publishEvent(new OrderCancelledEvent(order.getId()));

        // P5: 已付款订单取消需要同步做积分回扣 + 抵现返还
        if (order.getStatus() != null && order.getStatus() == 1) {
            Long orderId = order.getId();
            // ① 查原支付发放的积分数（source='order_pay', source_id=orderId）
            PointsRecord payRecord = pointsRecordMapper.selectLatestBySource(userId, "order_pay", orderId);
            // ⚠️ amount 是 BigDecimal，取整（积分都是整数）
            int earned = (payRecord != null && payRecord.getAmount() != null)
                    ? payRecord.getAmount().intValue() : 0;
            int pointsDeduct = (order.getPointsDeduct() != null) ? order.getPointsDeduct() : 0;

            // ② 幂等判断：是否已回扣/已返还（超时取消与主动取消并发时只处理一次）
            boolean needCancel = earned > 0
                    && !pointsRecordMapper.existsByIdempotent(userId, "order_cancel", orderId);
            boolean needRefund = pointsDeduct > 0
                    && !pointsRecordMapper.existsByIdempotent(userId, "order_cancel_refund", orderId);

            // ③ 原子调整余额（用 setSql 在原值上增减，避免并发读旧值覆盖）
            //    净变化 = 返还的抵现积分 - 回扣的发放积分
            int netChange = (needRefund ? pointsDeduct : 0) - (needCancel ? earned : 0);
            if (netChange != 0) {
                int updateRows = userMapper.update(null,
                        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                                .eq(User::getId, userId)
                                .setSql("points_balance = points_balance + " + netChange)
                                .ge(User::getPointsBalance, netChange > 0 ? 0 : -netChange));
                if (updateRows == 0) {
                    throw new BizException("订单取消时积分状态已变化，请刷新后重试");
                }
            }

            // ④ 查调整后余额（写流水 balance_after 用）
            User afterUser = userMapper.selectById(userId);
            int balanceAfter = afterUser != null && afterUser.getPointsBalance() != null
                    ? afterUser.getPointsBalance() : 0;

            // ⑤ 幂等写流水记录（各自独立幂等）
            if (needCancel) {
                PointsRecord cancelRecord = new PointsRecord();
                cancelRecord.setUserId(userId);
                cancelRecord.setChangeType(2);
                cancelRecord.setAmount(new BigDecimal(-earned));
                cancelRecord.setBalanceAfter(balanceAfter);
                cancelRecord.setSource("order_cancel");
                cancelRecord.setSourceId(orderId);
                cancelRecord.setCreatedAt(java.time.LocalDateTime.now());
                pointsRecordMapper.insert(cancelRecord);
            }
            if (needRefund) {
                PointsRecord refundRecord = new PointsRecord();
                refundRecord.setUserId(userId);
                refundRecord.setChangeType(1);
                refundRecord.setAmount(new BigDecimal(pointsDeduct));
                refundRecord.setBalanceAfter(balanceAfter);
                refundRecord.setSource("order_cancel_refund");
                refundRecord.setSourceId(orderId);
                refundRecord.setCreatedAt(java.time.LocalDateTime.now());
                pointsRecordMapper.insert(refundRecord);
            }
            // total_spent 回退（原子减）
            if (order.getPayAmount() != null && order.getPayAmount().compareTo(BigDecimal.ZERO) > 0) {
                userMapper.update(null,
                        new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                                .eq(User::getId, userId)
                                .setSql("total_spent = total_spent - " + order.getPayAmount())
                                .ge(User::getTotalSpent, order.getPayAmount()));
            }
            // 清除余额缓存
            pointsBalanceCache.clear(userId);
            log.info("[积分回扣] userId={}, orderId={}, earned={}, pointsDeduct={}",
                    userId, orderId, earned, pointsDeduct);
        }
        log.info("[订单] 取消成功 orderNo={}, reason={}", orderNo, reason);
    }

    /**
     * 查询订单详情
     */
    @Override
    public OrderDTO getDetail(Long userId, String orderNo) {
        Order order = getOrderByNo(userId, orderNo);

        // 查询明细
        List<OrderItem> items = orderItemMapper.selectList(
                new LambdaQueryWrapper<OrderItem>().eq(OrderItem::getOrderId, order.getId()));
        return toDTO(order, items);
    }

    // ==================== 内部工具方法 ====================

    /**
     * 查询订单并校验归属
     *
     * <p><b>⚠️ 为什么要校验 userId？</b></p>
     * 防止用户 A 通过订单号查看/操作用户 B 的订单（越权）。
     * 订单号是唯一的，但必须属于当前登录用户。
     */
    private Order getOrderByNo(Long userId, String orderNo) {
        Order order = orderMapper.selectOne(
                new LambdaQueryWrapper<Order>()
                        .eq(Order::getOrderNo, orderNo)
                        .eq(Order::getUserId, userId)
        );
        if (order == null) {
            throw new BizException("订单不存在");
        }
        return order;
    }

    /**
     * 根据会员等级码查询折扣率
     *
     * <p><b>⚠️ 查不到等级配置怎么办？</b></p>
     * 兜底返回 1.00（无折扣），防止脏数据导致 NPE。
     */
    private BigDecimal getMemberDiscountRate(String levelCode) {
        MemberLevelConfig config = memberLevelConfigMapper.selectByCode(levelCode);
        return config != null ? config.getDiscount() : BigDecimal.ONE;
    }

    /**
     * "立即购买"场景：根据请求中的 skuId/quantity 组装购物车条目
     *
     * <p><b>为什么还要查数据库？</b></p>
     * 前端只传了 skuId 和 quantity，商品名称/图片/价格需要从 DB 查询，
     * 组装成与购物车一致的 CartItemVO，后续逻辑统一处理。
     *
     * <p><b>⚠️ 为什么 name/image 必须查 SPU？</b></p>
     * order_item.name 是 NOT NULL 字段（无默认值），
     * 如果这里不设置 name，插入订单明细会报错
     * "Field 'name' doesn't have a default value"。
     */
    private List<CartItemVO> buildItemsFromDirectBuy(OrderCreateRequest request) {
        List<CartItemVO> items = new ArrayList<>();
        for (OrderCreateRequest.DirectBuyItem buyItem : request.getItems()) {
            Sku sku = skuMapper.selectById(buyItem.getSkuId());
            if (sku == null || sku.getStatus() != 1) {
                throw new BizException("商品不存在或已下架");
            }
            CartItemVO vo = new CartItemVO();
            vo.setSkuId(sku.getId());
            vo.setSpuId(sku.getSpuId());
            vo.setPrice(sku.getPrice());
            vo.setSpec(sku.getSpec());
            vo.setImage(sku.getImage());
            vo.setQuantity(buyItem.getQuantity());

            // ⚠️ 必须查 SPU 拿名称（order_item.name 是 NOT NULL）
            Spu spu = spuMapper.selectById(sku.getSpuId());
            vo.setName(spu != null ? spu.getName() : "未知商品");
            if (vo.getImage() == null && spu != null) {
                vo.setImage(spu.getImage());
            }
            items.add(vo);
        }
        return items;
    }

    /**
     * Order 实体 → OrderDTO（含明细转换）
     */
    private OrderDTO toDTO(Order order, List<OrderItem> items) {
        OrderDTO dto = new OrderDTO();
        dto.setId(order.getId());
        dto.setOrderNo(order.getOrderNo());
        dto.setUserId(order.getUserId());
        dto.setTotalAmount(order.getTotalAmount());
        dto.setDiscountAmount(order.getDiscountAmount());
        dto.setCouponAmount(order.getCouponAmount());
        dto.setPointsDeduct(order.getPointsDeduct());
        dto.setPointsCost(order.getPointsCost());
        dto.setPayAmount(order.getPayAmount());
        dto.setStatus(order.getStatus());
        dto.setExpireTime(order.getExpireTime());
        dto.setPaidAt(order.getPaidAt());
        dto.setCancelReason(order.getCancelReason());
        dto.setCreatedAt(order.getCreatedAt());

        // 明细转换
        List<OrderItemVO> itemVOs = items.stream().map(item -> {
            OrderItemVO vo = new OrderItemVO();
            vo.setId(item.getId());
            vo.setOrderId(item.getOrderId());
            vo.setSkuId(item.getSkuId());
            vo.setSpuId(item.getSpuId());
            vo.setName(item.getName());
            vo.setImage(item.getImage());
            vo.setSpec(item.getSpec());
            vo.setPrice(item.getPrice());
            vo.setQuantity(item.getQuantity());
            vo.setSubtotal(item.getSubtotal());
            return vo;
        }).toList();
        dto.setItems(itemVOs);
        return dto;
    }
}
