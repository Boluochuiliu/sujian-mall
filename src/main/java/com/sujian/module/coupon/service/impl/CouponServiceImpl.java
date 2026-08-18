package com.sujian.module.coupon.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sujian.common.constant.RedisKey;
import com.sujian.common.exception.BizException;
import com.sujian.module.coupon.dto.CouponCreateRequest;
import com.sujian.module.coupon.dto.CouponVO;
import com.sujian.module.coupon.dto.UserCouponVO;
import com.sujian.module.coupon.entity.Coupon;
import com.sujian.module.coupon.entity.UserCoupon;
import com.sujian.module.coupon.mapper.CouponMapper;
import com.sujian.module.coupon.mapper.UserCouponMapper;
import com.sujian.module.coupon.mq.CouponFlashProducer;
import com.sujian.module.coupon.service.CouponService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateIntervalUnit;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 优惠券服务实现（P4）
 *
 * <p><b>💡 抢券与秒杀的异同：</b></p>
 * <pre>
 * 相同：都是"限量抢" → 都用 Lua 原子扣减 + Redisson 限流 + MQ 异步落库
 * 不同：
 *   秒杀扣的是"活动库存"（seckill:stock:{activityId}）
 *   抢券扣的是"每场限量"（coupon:flash:{couponId}，每日 11/20 点预热重置）
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CouponServiceImpl implements CouponService {

    private final CouponMapper couponMapper;
    private final UserCouponMapper userCouponMapper;
    private final CouponFlashProducer couponFlashProducer;
    private final StringRedisTemplate stringRedisTemplate;
    private final RedissonClient redissonClient;

    /** 抢券接口限流 QPS */
    private static final int RATE_LIMIT = 200;

    /**
     * 创建优惠券模板
     */
    @Override
    public Long createCoupon(CouponCreateRequest request) {
        Coupon coupon = new Coupon();
        coupon.setCouponName(request.getCouponName());
        coupon.setCouponType(request.getCouponType());
        coupon.setMinAmount(request.getMinAmount());
        coupon.setDiscount(request.getDiscount());
        coupon.setTotalCount(request.getTotalCount() != null ? request.getTotalCount() : -1);
        coupon.setFlashCount(request.getFlashCount() != null ? request.getFlashCount() : 0);
        coupon.setFlashPerDay(request.getFlashPerDay() != null ? request.getFlashPerDay() : 0);
        coupon.setValidDays(request.getValidDays() != null ? request.getValidDays() : 7);
        coupon.setStatus(1);  // 默认启用
        couponMapper.insert(coupon);
        return coupon.getId();
    }

    /**
     * 限量券列表（用户端展示）
     */
    @Override
    public List<CouponVO> listFlashCoupons() {
        return couponMapper.selectList(
                new LambdaQueryWrapper<Coupon>()
                        .eq(Coupon::getStatus, 1)
                        .gt(Coupon::getFlashCount, 0)
                        .orderByDesc(Coupon::getCreatedAt))
                .stream()
                .map(CouponVO::from)
                .toList();
    }

    /**
     * 用户抢券（核心）
     *
     * <p><b>流程：</b></p>
     * <ol>
     *   <li>Redisson 限流（QPS 200）</li>
     *   <li>校验券模板（flash_count > 0 且 status=1）</li>
     *   <li>Lua 原子操作：扣减 Redis 库存 + 标记已领用户</li>
     *   <li>成功 → 发 MQ 异步落库</li>
     * </ol>
     *
     * <p><b>⚠️ Lua 返回值语义：</b></p>
     * <ul>
     *   <li>1 = 抢券成功（DECR 库存 + SADD 用户）</li>
     *   <li>0 = 已领过（SISMEMBER 命中）</li>
     *   <li>-1 = 已领完（库存 ≤ 0）</li>
     * </ul>
     */
    @Override
    public void flash(Long userId, Long couponId) {
        // 1. 限流
        RRateLimiter limiter = redissonClient.getRateLimiter("coupon:rate:" + couponId);
        limiter.trySetRate(RateType.OVERALL, RATE_LIMIT, 1, RateIntervalUnit.SECONDS);
        if (!limiter.tryAcquire(1)) {
            throw new BizException("系统繁忙，请稍后重试");
        }

        // 2. 校验券模板
        Coupon coupon = couponMapper.selectById(couponId);
        if (coupon == null || coupon.getStatus() != 1 || coupon.getFlashCount() == null || coupon.getFlashCount() <= 0) {
            throw new BizException("该优惠券不在抢券活动中");
        }

        // 3. Lua 原子操作
        String session = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHH"));
        String stockKey = RedisKey.COUPON_FLASH_PREFIX + couponId;
        String userKey = RedisKey.COUPON_FLASH_USER_PREFIX + couponId + ":" + session;

        String lua = """
                if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
                    return 0
                end
                local stock = tonumber(redis.call('GET', KEYS[1]))
                if stock == nil or stock <= 0 then
                    return -1
                end
                redis.call('DECR', KEYS[1])
                redis.call('SADD', KEYS[2], ARGV[1])
                return 1
                """;

        DefaultRedisScript<Long> script = new DefaultRedisScript<>(lua, Long.class);
        Long result = stringRedisTemplate.execute(script, List.of(stockKey, userKey), String.valueOf(userId));

        // 4. 根据结果处理
        if (result == null || result == -1L) {
            throw new BizException("券已被抢完");
        }
        if (result == 0L) {
            throw new BizException("您已领过该券");
        }

        // 5. 发 MQ 异步落库
        couponFlashProducer.sendMessage(couponId, userId);
        log.info("[抢券] 成功 userId={}, couponId={}", userId, couponId);
    }

    /**
     * 我的优惠券（未使用优先）
     */
    @Override
    public List<UserCouponVO> myCoupons(Long userId) {
        List<UserCoupon> list = userCouponMapper.selectList(
                new LambdaQueryWrapper<UserCoupon>()
                        .eq(UserCoupon::getUserId, userId)
                        .orderByAsc(UserCoupon::getStatus)
                        .orderByDesc(UserCoupon::getReceiveTime));

        return list.stream().map(uc -> {
            UserCouponVO vo = UserCouponVO.from(uc);
            // 嵌套模板信息
            Coupon coupon = couponMapper.selectById(uc.getCouponId());
            if (coupon != null) {
                vo.setCoupon(CouponVO.from(coupon));
            }
            return vo;
        }).toList();
    }

    /**
     * 券模板分页（管理端）
     */
    @Override
    public Map<String, Object> adminList(Long page, Long size) {
        Page<Coupon> result = couponMapper.selectPage(
                new Page<>(page, size),
                new LambdaQueryWrapper<Coupon>().orderByDesc(Coupon::getCreatedAt));

        List<CouponVO> list = result.getRecords().stream().map(CouponVO::from).toList();
        Map<String, Object> data = new HashMap<>();
        data.put("list", list);
        data.put("total", result.getTotal());
        return data;
    }

    /**
     * 启用/停用券模板
     */
    @Override
    public void toggleStatus(Long id, Integer status) {
        Coupon coupon = couponMapper.selectById(id);
        if (coupon == null) {
            throw new BizException("优惠券不存在");
        }
        coupon.setStatus(status);
        couponMapper.updateById(coupon);
    }

    /**
     * 删除券模板
     */
    @Override
    public void delete(Long id) {
        couponMapper.deleteById(id);
    }
}
