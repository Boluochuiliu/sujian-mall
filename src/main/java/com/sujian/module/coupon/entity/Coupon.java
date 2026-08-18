package com.sujian.module.coupon.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 优惠券模板实体
 *
 * <p><b>对应数据库表：</b>coupon</p>
 *
 * <p><b>💡 coupon_type 语义（⚠️ discount 字段含义随类型变化）：</b></p>
 * <pre>
 * 1 = 满减券：min_amount 满 X 元可用，discount = 固定减免金额（如满100减20）
 * 2 = 折扣券：min_amount 满 X 元可用，discount = 折扣率（如 0.80 = 8折）
 * 3 = 无门槛券：无条件使用，discount = 减免金额（如 10 = 减10元）
 * </pre>
 *
 * <p><b>限量抢券字段：</b></p>
 * <ul>
 *   <li>flash_count：每场限量张数（预热时写入 Redis）</li>
 *   <li>flash_per_day：每日场次数（预留，可扩展）</li>
 *   <li>valid_days：领取后有效天数</li>
 * </ul>
 */
@Data
@TableName("coupon")
public class Coupon {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 优惠券名称 */
    private String couponName;

    /** 券类型：1=满减 2=折扣 3=无门槛 */
    private Integer couponType;

    /** 使用门槛金额（满 X 元可用，无门槛券为 null） */
    private BigDecimal minAmount;

    /** 减免金额（满减/无门槛）或折扣率（折扣券） */
    private BigDecimal discount;

    /** 总发放量（-1 表示不限） */
    private Integer totalCount;

    /** 每场限量抢券数量 */
    private Integer flashCount;

    /** 每日限量数量 */
    private Integer flashPerDay;

    /** 领取后有效天数 */
    private Integer validDays;

    /** 状态：0=停用 1=启用 */
    private Integer status;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
