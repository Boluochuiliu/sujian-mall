package com.sujian.module.coupon.dto;

import com.sujian.module.coupon.entity.UserCoupon;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户优惠券 VO（返回给前端）
 *
 * <p><b>字段对齐（前端 types.ts 的 UserCoupon）：</b></p>
 * <pre>
 * { id, couponId, userId, couponNo, status, receiveTime, expireTime,
 *   usedOrderId, usedAt, coupon(CouponVO) }
 *
 * coupon 字段嵌套模板信息，前端展示券面（名称/类型/面额）用。
 * </pre>
 */
@Data
public class UserCouponVO {

    private Long id;
    private Long couponId;
    private Long userId;
    private String couponNo;
    private Integer status;
    private LocalDateTime receiveTime;
    private LocalDateTime expireTime;
    private Long usedOrderId;
    private LocalDateTime usedAt;

    /** 嵌套的券模板信息 */
    private CouponVO coupon;

    /**
     * 从实体转换（不含模板信息）
     */
    public static UserCouponVO from(UserCoupon uc) {
        UserCouponVO vo = new UserCouponVO();
        vo.setId(uc.getId());
        vo.setCouponId(uc.getCouponId());
        vo.setUserId(uc.getUserId());
        vo.setCouponNo(uc.getCouponNo());
        vo.setStatus(uc.getStatus());
        vo.setReceiveTime(uc.getReceiveTime());
        vo.setExpireTime(uc.getExpireTime());
        vo.setUsedOrderId(uc.getUsedOrderId());
        vo.setUsedAt(uc.getUsedAt());
        return vo;
    }
}
