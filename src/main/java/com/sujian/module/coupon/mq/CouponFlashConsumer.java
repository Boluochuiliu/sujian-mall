package com.sujian.module.coupon.mq;

import com.sujian.common.constant.MQConstants;
import com.sujian.common.util.OrderNoGenerator;
import com.sujian.module.coupon.entity.Coupon;
import com.sujian.module.coupon.entity.UserCoupon;
import com.sujian.module.coupon.mapper.CouponMapper;
import com.sujian.module.coupon.mapper.UserCouponMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 抢券消费者（监听 coupon.flash.queue）
 *
 * <p><b>💡 异步写库流程：</b></p>
 * <pre>
 * 用户抢券成功（Redis 层）→ 发 MQ → 本 Consumer：
 *   1. 查券模板（拿 valid_days）
 *   2. 生成 coupon_no（FLASH + 时间戳 + 6位随机）
 *   3. 计算 expire_time = now + valid_days
 *   4. INSERT user_coupon（status=0 未使用）
 * </pre>
 *
 * <p><b>⚠️ 幂等性考虑：</b></p>
 * MQ 重投时可能重复 INSERT，但 Redis 层 SADD 已防了同一用户重复抢，
 * 且 user_coupon 有 coupon_no 唯一索引兜底，重复 INSERT 会抛异常被 MQ 重试。
 * （本阶段先保持简单，P4 完整版可加 coupon_id+user_id 幂等判断）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponFlashConsumer {

    private final CouponMapper couponMapper;
    private final UserCouponMapper userCouponMapper;
    private final OrderNoGenerator orderNoGenerator;

    @RabbitListener(queues = MQConstants.COUPON_FLASH_QUEUE)
    public void onMessage(CouponFlashMessage message) {
        Long couponId = message.getCouponId();
        Long userId = message.getUserId();

        // 1. 查券模板
        Coupon coupon = couponMapper.selectById(couponId);
        if (coupon == null) {
            log.warn("[抢券] 券模板不存在，跳过 couponId={}", couponId);
            return;
        }

        // 2. 生成券编号：FLASH + yyyyMMddHHmmss + 6位随机
        String date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        int random = ThreadLocalRandom.current().nextInt(100000, 1000000);
        String couponNo = "FLASH" + date + random;

        // 3. 计算到期时间
        int validDays = coupon.getValidDays() != null ? coupon.getValidDays() : 7;

        // 4. 插入用户券
        UserCoupon uc = new UserCoupon();
        uc.setCouponId(couponId);
        uc.setUserId(userId);
        uc.setCouponNo(couponNo);
        uc.setStatus(0);  // 未使用
        uc.setReceiveTime(LocalDateTime.now());
        uc.setExpireTime(LocalDateTime.now().plusDays(validDays));
        userCouponMapper.insert(uc);

        log.info("[抢券] 发券成功 userId={}, couponId={}, couponNo={}", userId, couponId, couponNo);
    }
}
