package com.sujian.module.coupon.dto;

import com.sujian.module.coupon.entity.Coupon;
import lombok.Data;

/**
 * 优惠券模板 VO（返回给前端）
 *
 * <p><b>字段对齐（前端 types.ts 的 Coupon）：</b></p>
 * <pre>
 * { id, couponName, couponType, minAmount, discount, totalCount,
 *   flashCount, flashPerDay, validDays, status }
 * </pre>
 */
@Data
public class CouponVO {

    private Long id;
    private String couponName;
    private Integer couponType;
    private java.math.BigDecimal minAmount;
    private java.math.BigDecimal discount;
    private Integer totalCount;
    private Integer flashCount;
    private Integer flashPerDay;
    private Integer validDays;
    private Integer status;

    /**
     * 从实体转换
     */
    public static CouponVO from(Coupon c) {
        CouponVO vo = new CouponVO();
        vo.setId(c.getId());
        vo.setCouponName(c.getCouponName());
        vo.setCouponType(c.getCouponType());
        vo.setMinAmount(c.getMinAmount());
        vo.setDiscount(c.getDiscount());
        vo.setTotalCount(c.getTotalCount());
        vo.setFlashCount(c.getFlashCount());
        vo.setFlashPerDay(c.getFlashPerDay());
        vo.setValidDays(c.getValidDays());
        vo.setStatus(c.getStatus());
        return vo;
    }
}
