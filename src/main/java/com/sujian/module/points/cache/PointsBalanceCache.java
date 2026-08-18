package com.sujian.module.points.cache;

import com.sujian.common.constant.RedisKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 积分余额缓存（读多写少场景的 Redis 加速）
 *
 * <p><b>💡 缓存策略（Cache-Aside 旁路缓存）：</b></p>
 * <pre>
 * 读：先查 Redis → 命中直接返回 → 未命中查 DB → 写回 Redis（TTL 5min）
 * 写：直接写 DB → 删 Redis（下次读时回源，保证一致性）
 *
 * 为什么用"删缓存"而不是"更新缓存"？
 *   更新缓存容易出错（DB 和缓存可能不一致），删除更简单可靠。
 *   下次读取时重新查 DB 写入，代价是多一次 DB 查询，但保证一致性。
 * </pre>
 *
 * <p><b>Key：</b>points:balance:{userId} → String</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PointsBalanceCache {

    private final StringRedisTemplate stringRedisTemplate;

    /** 缓存 TTL：5 分钟 */
    private static final Duration TTL = Duration.ofMinutes(5);

    /**
     * 读取积分余额缓存
     *
     * @param userId 用户 ID
     * @return 缓存中的积分余额（未命中返回 null）
     */
    public Integer get(Long userId) {
        String value = stringRedisTemplate.opsForValue()
                .get(RedisKey.POINTS_BALANCE_PREFIX + userId);
        if (value == null) {
            return null;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 写入积分余额缓存
     *
     * @param userId 用户 ID
     * @param balance 积分余额
     */
    public void set(Long userId, Integer balance) {
        stringRedisTemplate.opsForValue()
                .set(RedisKey.POINTS_BALANCE_PREFIX + userId, String.valueOf(balance), TTL);
    }

    /**
     * 清除积分余额缓存（写操作后调用，保证下次读到最新值）
     *
     * @param userId 用户 ID
     */
    public void clear(Long userId) {
        stringRedisTemplate.delete(RedisKey.POINTS_BALANCE_PREFIX + userId);
    }
}
