package com.sujian.module.points.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 积分流水 VO（返回给前端）
 *
 * <p><b>字段对齐（前端 types.ts 的 PointsRecord）：</b></p>
 * <pre>
 * { id, userId, changeType, amount, balanceAfter, source, sourceId, remark, createdAt }
 * </pre>
 */
@Data
public class PointsRecordVO {

    private Long id;

    private Long userId;

    /** 变动类型：1=获得 2=消耗 */
    private Integer changeType;

    /** 变动积分数（正数=获得，负数=消耗） */
    private BigDecimal amount;

    /** 变动后余额 */
    private Integer balanceAfter;

    /** 来源 */
    private String source;

    /** 来源业务 ID */
    private Long sourceId;

    /** 备注 */
    private String remark;

    private LocalDateTime createdAt;
}
