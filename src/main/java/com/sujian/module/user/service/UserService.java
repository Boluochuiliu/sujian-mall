package com.sujian.module.user.service;

import com.sujian.module.user.dto.LoginRequest;
import com.sujian.module.user.dto.LoginResponse;
import com.sujian.module.user.dto.UserInfoVO;
import com.sujian.module.user.dto.RegisterRequest;

public interface UserService {

    /**
     * 用户注册
     *
     * @param request 注册请求（username + password）
     */
    void register(RegisterRequest request);

    /**
     * 用户登录
     *
     * @param request 登录请求
     * @return JWT Token 及用户基本信息
     */
    LoginResponse login(LoginRequest request);

    /**
     * 获取当前登录用户信息
     *
     * @param userId 当前用户 ID（从 UserContext 获取）
     * @return 用户信息 VO
     */
    UserInfoVO getUserInfo(Long userId);
}
