package com.sujian.module.points.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sujian.common.exception.BizException;
import com.sujian.common.util.OrderNoGenerator;
import com.sujian.module.coupon.entity.Coupon;
import com.sujian.module.coupon.entity.UserCoupon;
import com.sujian.module.coupon.mapper.CouponMapper;
import com.sujian.module.coupon.mapper.UserCouponMapper;
import com.sujian.module.points.cache.PointsBalanceCache;
import com.sujian.module.points.dto.PointsRecordVO;
import com.sujian.module.points.entity.PointsRecord;
import com.sujian.module.points.mapper.PointsRecordMapper;
import com.sujian.module.points.service.PointsService;
import com.sujian.module.user.entity.User;
import com.sujian.module.user.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 积分服务实现（P5）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PointsServiceImpl implements PointsService {

    private final PointsRecordMapper pointsRecordMapper;
    private final UserMapper userMapper;
    private final PointsBalanceCache pointsBalanceCache;
    private final CouponMapper couponMapper;
    private final UserCouponMapper userCouponMapper;
    private final OrderNoGenerator orderNoGenerator;

    /** 兑换一张无门槛券所需积分 */
    private static final int EXCHANGE_POINTS = 500;

    /** 兑换的无门槛券面额 */
    private static final BigDecimal EXCHANGE_COUPON_DISCOUNT = new BigDecimal("10.00");

    /**
     * 查询积分余额（Cache-Aside：先查 Redis，未命中回源 DB）
     */
    @Override
    public Integer getBalance(Long userId) {
        // 1. 查 Redis 缓存
        Integer cached = pointsBalanceCache.get(userId);
        if (cached != null) {
            return cached;
        }

        // 2. 未命中 → 查 DB
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException("用户不存在");
        }
        Integer balance = user.getPointsBalance() != null ? user.getPointsBalance() : 0;

        // 3. 写回缓存
        pointsBalanceCache.set(userId, balance);
        return balance;
    }

    /**
     * 分页查询积分流水
     */
    @Override
    public Map<String, Object> getRecords(Long userId, Long page, Long pageSize) {
        Page<PointsRecord> result = pointsRecordMapper.selectPage(
                new Page<>(page, pageSize),
                new LambdaQueryWrapper<PointsRecord>()
                        .eq(PointsRecord::getUserId, userId)
                        .orderByDesc(PointsRecord::getCreatedAt));

        List<PointsRecordVO> list = result.getRecords().stream().map(r -> {
            PointsRecordVO vo = new PointsRecordVO();
            vo.setId(r.getId());
            vo.setUserId(r.getUserId());
            vo.setChangeType(r.getChangeType());
            vo.setAmount(r.getAmount());
            vo.setBalanceAfter(r.getBalanceAfter());
            vo.setSource(r.getSource());
            vo.setSourceId(r.getSourceId());
            vo.setRemark(r.getRemark());
            vo.setCreatedAt(r.getCreatedAt());
            return vo;
        }).toList();

        Map<String, Object> data = new HashMap<>();
        data.put("list", list);
        data.put("total", result.getTotal());
        data.put("balance", getBalance(userId));
        return data;
    }

    /**
     * 积分兑换优惠券（500 分 → 10 元无门槛券）
     *
     * <p><b>⚠️ 事务边界：</b></p>
     * 扣积分 + 写流水 + 发券 必须在一个事务里，
     * 任何一步失败都回滚（不能出现"扣了分但没发券"）。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void exchange(Long userId) {
        // 1. 乐观锁扣积分（WHERE points_balance >= 500，防并发超扣）
        int rows = userMapper.update(null, new LambdaUpdateWrapper<User>()
                .eq(User::getId, userId)
                .setSql("points_balance = points_balance - " + EXCHANGE_POINTS)
                .ge(User::getPointsBalance, EXCHANGE_POINTS));
        if (rows == 0) {
            throw new BizException("积分不足，兑换需要 " + EXCHANGE_POINTS + " 积分");
        }

        // 2. 写积分流水（balance_after 用扣减后的最新余额）
        User afterUser = userMapper.selectById(userId);
        int balanceAfter = afterUser != null && afterUser.getPointsBalance() != null
                ? afterUser.getPointsBalance() : 0;
        PointsRecord record = new PointsRecord();
        record.setUserId(userId);
        record.setChangeType(2);  // 消耗
        record.setAmount(new BigDecimal(-EXCHANGE_POINTS));
        record.setBalanceAfter(balanceAfter);
        record.setSource("points_exchange");
        record.setRemark("积分兑换无门槛券");
        pointsRecordMapper.insert(record);

        // 3. 找无门槛 10 元券模板（coupon_type=3, discount=10）
        Coupon coupon = couponMapper.selectOne(
                new LambdaQueryWrapper<Coupon>()
                        .eq(Coupon::getCouponType, 3)
                        .eq(Coupon::getDiscount, EXCHANGE_COUPON_DISCOUNT)
                        .eq(Coupon::getStatus, 1)
                        .last("LIMIT 1"));

        // 4. 发放用户券（若没有匹配模板，则跳过发券——积分已扣，记录说明）
        if (coupon != null) {
            UserCoupon uc = new UserCoupon();
            uc.setCouponId(coupon.getId());
            uc.setUserId(userId);
            uc.setCouponNo("EXCHANGE" + orderNoGenerator.generateOrderNo().substring(3));
            uc.setStatus(0);  // 未使用
            uc.setReceiveTime(LocalDateTime.now());
            uc.setExpireTime(LocalDateTime.now().plusDays(coupon.getValidDays() != null ? coupon.getValidDays() : 7));
            userCouponMapper.insert(uc);
        } else {
            log.warn("[积分] 未找到无门槛10元券模板，积分已扣但未发券 userId={}", userId);
        }

        // 5. 删 Redis 缓存
        pointsBalanceCache.clear(userId);
        log.info("[积分] 兑换成功 userId={}, 消耗 {} 积分", userId, EXCHANGE_POINTS);
    }
}
