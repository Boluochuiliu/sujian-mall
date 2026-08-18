package com.sujian.module.points.mq;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sujian.common.constant.MQConstants;
import com.sujian.module.points.cache.PointsBalanceCache;
import com.sujian.module.points.entity.PointsRecord;
import com.sujian.module.points.mapper.PointsRecordMapper;
import com.sujian.module.user.entity.User;
import com.sujian.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 积分发放消费者（监听 points.queue）
 *
 * <p><b>💡 积分发放流程：</b></p>
 * <pre>
 * 订单支付成功 → OrderEventListener(AFTER_COMMIT) → PointsProducer 发消息
 *   → 本 Consumer 消费：
 *     1. 幂等检查：该订单是否已发过积分（source='order_pay' AND source_id=orderId）
 *     2. 计算积分：floor(payAmount)（向下取整，比如付 199.9 元 → 199 分）
 *     3. INSERT points_record（审计流水）
 *     4. UPDATE sys_user SET points_balance += 积分（乐观锁防并发）
 *     5. 更新 Redis 缓存
 * </pre>
 *
 * <p><b>⚠️ 为什么需要幂等？</b></p>
 * MQ 消费失败会重投（默认无限重试），如果第 2 次投递时不检查，
 * 积分会被发两次 → 用户白嫖积分 ❌
 * 幂等判断：points_record 里是否已有 source='order_pay' + source_id=orderId 的记录。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PointsConsumer {

    private final PointsRecordMapper pointsRecordMapper;
    private final UserMapper userMapper;
    private final PointsBalanceCache pointsBalanceCache;

    @RabbitListener(queues = MQConstants.POINTS_QUEUE)
    public void onMessage(PointsMessage message) {
        Long userId = message.getUserId();
        Long orderId = message.getOrderId();
        BigDecimal payAmount = message.getPayAmount();

        // 1. 幂等检查：该订单是否已发过积分
        PointsRecord existing = pointsRecordMapper.selectLatestBySource(userId, "order_pay", orderId);
        if (existing != null) {
            log.info("[积分] 订单已发放过积分，跳过 orderId={}", orderId);
            return;
        }

        // 2. 计算积分：floor(payAmount)
        int points = payAmount.setScale(0, RoundingMode.DOWN).intValue();
        if (points <= 0) {
            log.info("[积分] 实付金额不足1元，无积分可发 orderId={}", orderId);
            return;
        }

        // 3. 查用户当前余额（用于写 balance_after）
        User user = userMapper.selectById(userId);
        if (user == null) {
            log.warn("[积分] 用户不存在，跳过 userId={}", userId);
            return;
        }
        int balanceAfter = (user.getPointsBalance() != null ? user.getPointsBalance() : 0) + points;

        // 4. INSERT 流水
        PointsRecord record = new PointsRecord();
        record.setUserId(userId);
        record.setChangeType(1);  // 获得
        record.setAmount(new BigDecimal(points));
        record.setBalanceAfter(balanceAfter);
        record.setSource("order_pay");
        record.setSourceId(orderId);
        record.setRemark("订单支付赠送积分");
        pointsRecordMapper.insert(record);

        // 5. 更新余额（乐观锁：WHERE id=? 即可，因为幂等检查已挡住重复发放）
        userMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .setSql("points_balance = points_balance + " + points));

        // 6. 更新 Redis 缓存
        pointsBalanceCache.clear(userId);

        log.info("[积分] 发放成功 userId={}, points={}, orderId={}, balanceAfter={}",
                userId, points, orderId, balanceAfter);
    }
}
