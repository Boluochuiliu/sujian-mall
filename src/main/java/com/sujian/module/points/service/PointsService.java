package com.sujian.module.points.service;

import java.util.List;

/**
 * 积分服务接口（P5）
 */
public interface PointsService {

    /**
     * 查询积分余额（Redis 缓存优先，未命中回源 DB）
     *
     * @param userId 用户 ID
     * @return 当前积分余额
     */
    Integer getBalance(Long userId);

    /**
     * 分页查询积分流水
     *
     * @param userId   用户 ID
     * @param page     页码
     * @param pageSize 每页条数
     * @return {list, total, balance}
     */
    java.util.Map<String, Object> getRecords(Long userId, Long page, Long pageSize);

    /**
     * 积分兑换优惠券（500 分 → 10 元无门槛券）
     *
     * <p><b>业务规则：</b></p>
     * <ol>
     *   <li>校验积分余额 ≥ 500</li>
     *   <li>乐观锁扣减积分（WHERE points_balance >= 500）</li>
     *   <li>写积分流水（source='points_exchange'）</li>
     *   <li>发一张无门槛 10 元券给用户（user_coupon）</li>
     *   <li>删 Redis 缓存</li>
     * </ol>
     *
     * @param userId 用户 ID
     */
    void exchange(Long userId);
}
