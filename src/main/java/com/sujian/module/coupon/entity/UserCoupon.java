package com.sujian.module.coupon.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 用户优惠券实体（用户领取/持有/使用的券）
 *
 * <p><b>对应数据库表：</b>user_coupon</p>
 *
 * <p><b>与 coupon 表的关系：</b></p>
 * <pre>
 * coupon.id ────────► user_coupon.coupon_id
 * （券模板）            （用户实例）
 *
 * coupon 表 = 券的设计稿（一张模板）
 * user_coupon 表 = 用户手里实际拿到的券（每张有独立编号、到期时间）
 * </pre>
 *
 * <p><b>status 状态：</b></p>
 * <ul>
 *   <li>0 = 未使用（可下单抵扣）</li>
 *   <li>1 = 已使用（下单时锁定）</li>
 *   <li>2 = 已过期（超时未用）</li>
 * </ul>
 */
@Data
@TableName("user_coupon")
public class UserCoupon {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 优惠券模板 ID（外键 → coupon.id） */
    private Long couponId;

    /** 持有用户 ID */
    private Long userId;

    /** 优惠券编号（全局唯一，如 FLASH20260812143025123456） */
    private String couponNo;

    /** 状态：0=未使用 1=已使用 2=已过期 */
    private Integer status;

    /** 领取时间 */
    private LocalDateTime receiveTime;

    /** 到期时间 */
    private LocalDateTime expireTime;

    /** 使用时的订单 ID */
    private Long usedOrderId;

    /** 使用时间 */
    private LocalDateTime usedAt;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
