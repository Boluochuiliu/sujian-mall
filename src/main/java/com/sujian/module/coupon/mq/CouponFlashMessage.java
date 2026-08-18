package com.sujian.module.coupon.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 抢券成功消息体
 *
 * <p><b>用途：</b></p>
 * 用户抢券成功（Lua 脚本扣减 Redis 库存 + 标记已领）后，
 * 发送此消息到 coupon.flash.queue，Consumer 异步写 user_coupon 表。
 *
 * <p><b>💡 为什么抢券要异步写库？</b></p>
 * 与秒杀同理：抢券接口要求响应快（毫秒级），
 * 真正落库（INSERT user_coupon）放 MQ 异步执行，削峰填谷。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CouponFlashMessage {

    /** 优惠券模板 ID */
    private Long couponId;

    /** 抢券用户 ID */
    private Long userId;
}
