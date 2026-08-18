package com.sujian.module.user.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户信息响应 DTO
 *
 * <p><b>字段对齐说明（与前端 types.ts 的 UserInfo 一致）：</b></p>
 * <pre>
 * 前端 UserInfo 定义：
 *   { id, username, phone, email, levelCode, levelName, discount,
 *     totalSpent, pointsBalance, role, status, createdAt }
 *
 * 为什么需要 totalSpent？
 *   P2 下单页（OrderSubmitView）用 userStore.userInfo.pointsBalance 显示积分，
 *   会员页用 totalSpent 显示累计消费和升级进度。
 * </pre>
 */
@Data
public class UserInfoVO {
    private Long id;
    private String username;
    private String phone;
    private String email;
    /** 会员等级码 */
    private String levelCode;
    /** 会员等级名称（从配置表关联查询） */
    private String levelName;
    /** 当前等级折扣率 */
    private BigDecimal discount;
    /** 累计消费金额（会员升级判断依据） */
    private BigDecimal totalSpent;
    /** 积分余额（P5 积分体系用） */
    private Integer pointsBalance;
    /** 角色 */
    private String role;
    /** 账号状态：0=禁用 1=正常 */
    private Integer status;
    /** 创建时间 */
    private LocalDateTime createdAt;
}
