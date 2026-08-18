package com.sujian.module.user.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 登录响应 DTO
 */
@Data
public class LoginResponse {
    /** JWT Token */
    private String token;
    /** 用户 ID */
    private Long userId;
    /** 会员等级码 */
    private String levelCode;
    /** 角色 */
    private String role;
}
