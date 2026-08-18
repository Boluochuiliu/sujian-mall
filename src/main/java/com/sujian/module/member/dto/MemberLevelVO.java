package com.sujian.module.member.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 会员等级信息 VO（返回给前端）
 *
 * <p><b>字段对齐说明（与前端 types.ts 的 MemberLevelInfo 一致）：</b></p>
 * <pre>
 * 前端 MemberLevelInfo 定义：
 *   { levelCode, levelName, discount, totalSpent, nextLevel? }
 *
 * nextLevel（下一等级）：
 *   { code, name, threshold, progress }
 *   progress = 当前累计消费 / 下一等级门槛 × 100（百分比）
 *   用于前端展示升级进度条。
 * </pre>
 */
@Data
public class MemberLevelVO {

    /** 当前等级码：REGULAR / SILVER / GOLD / BLACK */
    private String levelCode;

    /** 当前等级名称：普通会员 / 银卡会员 / ... */
    private String levelName;

    /** 当前等级折扣率（0.95 = 95折） */
    private BigDecimal discount;

    /** 累计消费金额（用于计算升级进度） */
    private BigDecimal totalSpent;

    /** 下一等级信息（已是最高等级时为 null） */
    private NextLevelVO nextLevel;

    /**
     * 下一等级信息（内部类）
     */
    @Data
    public static class NextLevelVO {
        /** 下一等级码 */
        private String code;
        /** 下一等级名称 */
        private String name;
        /** 升级所需累计消费门槛 */
        private BigDecimal threshold;
        /** 升级进度百分比（0-100） */
        private BigDecimal progress;
    }
}
