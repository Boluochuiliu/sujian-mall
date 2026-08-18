package com.sujian.module.coupon.service;

import com.sujian.module.coupon.dto.CouponCreateRequest;
import com.sujian.module.coupon.dto.CouponVO;
import com.sujian.module.coupon.dto.UserCouponVO;

import java.util.List;

/**
 * 优惠券服务接口（P4）
 */
public interface CouponService {

    /**
     * 创建优惠券模板（管理端）
     *
     * @param request 创建请求
     * @return 优惠券 ID
     */
    Long createCoupon(CouponCreateRequest request);

    /**
     * 限量券列表（用户端首页展示今日可抢的券）
     *
     * @return 启用状态的券模板列表
     */
    List<CouponVO> listFlashCoupons();

    /**
     * 用户抢券
     *
     * <p><b>流程：</b>限流 → 校验模板 → Lua 原子扣减 → 发 MQ 异步落库</p>
     *
     * @param userId   用户 ID
     * @param couponId 券模板 ID
     */
    void flash(Long userId, Long couponId);

    /**
     * 我的优惠券（未使用的优先）
     *
     * @param userId 用户 ID
     * @return 用户持有券列表（含模板信息）
     */
    List<UserCouponVO> myCoupons(Long userId);

    /**
     * 券模板分页（管理端）
     *
     * @param page 页码
     * @param size 每页条数
     * @return {list, total}
     */
    java.util.Map<String, Object> adminList(Long page, Long size);

    /**
     * 启用/停用券模板（管理端）
     *
     * @param id     券模板 ID
     * @param status 0=停用 1=启用
     */
    void toggleStatus(Long id, Integer status);

    /**
     * 删除券模板（管理端）
     *
     * @param id 券模板 ID
     */
    void delete(Long id);
}
