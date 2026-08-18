package com.sujian.module.coupon.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 创建优惠券模板请求 DTO
 *
 * <p><b>字段说明（对齐前端 admin.ts 的 adminCreateCoupon）：</b></p>
 * <pre>
 * couponType：1=满减 2=折扣 3=无门槛
 * discount 语义随类型变化：
 *   满减券 → 固定减免金额（如 20 = 满100减20）
 *   折扣券 → 折扣率（如 0.80 = 8折）
 *   无门槛 → 减免金额（如 10 = 立减10元）
 * </pre>
 */
@Data
public class CouponCreateRequest {

    @NotBlank(message = "优惠券名称不能为空")
    private String couponName;

    @NotNull(message = "券类型不能为空")
    private Integer couponType;

    /** 使用门槛金额（满 X 元可用；无门槛券可为 null） */
    private BigDecimal minAmount;

    /** 减免金额或折扣率（⚠️ 随 couponType 变化） */
    private BigDecimal discount;

    /** 总发放量（-1 不限） */
    private Integer totalCount;

    /** 每场限量抢券数量 */
    private Integer flashCount;

    /** 每日限量数量 */
    private Integer flashPerDay;

    /** 领取后有效天数 */
    private Integer validDays;
}
