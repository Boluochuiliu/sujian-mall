package com.sujian.module.coupon.scheduler;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sujian.common.constant.RedisKey;
import com.sujian.module.coupon.entity.Coupon;
import com.sujian.module.coupon.mapper.CouponMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 优惠券限量抢定时预热
 *
 * <p><b>💡 为什么需要预热？</b></p>
 * <pre>
 * 抢券请求全部打 Redis（毫秒级），如果 Redis 没库存，
 * 每次都要回源 DB 查 flash_count → 高并发下 DB 压力大。
 *
 * 预热 = 提前把每场限量数量从 DB 同步到 Redis：
 *   每日 11:00 / 20:00 两场，每场独立预热：
 *     SET coupon:flash:{couponId} flash_count    ← 本场可抢数量
 *     SADD coupon:flash:warm:{session} couponId  ← 标记本场已预热
 *
 * session 格式：yyyyMMddHH（如 2026081211 = 8月12日11点场）
 * </pre>
 *
 * <p><b>⚠️ 为什么用 SADD 标记已预热？</b></p>
 * 定时任务可能重复触发（重启、集群多实例），
 * SISMEMBER 判断本场是否已预热，已预热则跳过，保证幂等。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CouponFlashScheduler {

    private final CouponMapper couponMapper;
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 每日 11:00 和 20:00 定时预热
     */
    @Scheduled(cron = "0 0 11,20 * * ?")
    public void flashSaleScheduler() {
        String session = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHH"));
        log.info("[抢券预热] 开始 session={}", session);

        // 1. 查所有启用且限量的券
        List<Coupon> coupons = couponMapper.selectList(
                new LambdaQueryWrapper<Coupon>()
                        .eq(Coupon::getStatus, 1)
                        .gt(Coupon::getFlashCount, 0));

        for (Coupon coupon : coupons) {
            Long couponId = coupon.getId();
            String warmKey = RedisKey.COUPON_FLASH_WARM_PREFIX + session;

            // 2. 幂等检查：本场是否已预热
            Boolean already = stringRedisTemplate.opsForSet()
                    .isMember(warmKey, String.valueOf(couponId));
            if (Boolean.TRUE.equals(already)) {
                log.debug("[抢券预热] 本场已预热，跳过 couponId={}, session={}", couponId, session);
                continue;
            }

            // 3. 写入 Redis 库存 + 标记已预热
            String stockKey = RedisKey.COUPON_FLASH_PREFIX + couponId;
            stringRedisTemplate.opsForValue().set(stockKey, String.valueOf(coupon.getFlashCount()));
            stringRedisTemplate.opsForSet().add(warmKey, String.valueOf(couponId));

            log.info("[抢券预热] 预热成功 couponId={}, flashCount={}, session={}",
                    couponId, coupon.getFlashCount(), session);
        }
    }
}
