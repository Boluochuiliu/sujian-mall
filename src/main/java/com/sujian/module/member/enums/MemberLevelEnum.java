package com.sujian.module.member.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 会员等级枚举
 */
@Getter
@AllArgsConstructor
public enum MemberLevelEnum {

    REGULAR("REGULAR", "普通会员", 1.00, 0.00),
    SILVER("SILVER", "银卡会员", 0.95, 500.00),
    GOLD("GOLD", "金卡会员", 0.90, 2000.00),
    BLACK("BLACK", "黑卡会员", 0.85, 5000.00);

    /** 等级码 */
    private final String code;
    /** 等级名称 */
    private final String name;
    /** 折扣率 */
    private final double discount;
    /** 升级门槛（累计消费金额） */
    private final double threshold;
}
