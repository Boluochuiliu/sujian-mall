package com.sujian.config;

import com.sujian.auth.filter.JwtAuthenticationFilter;
import com.sujian.common.util.JwtUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Spring Security 配置类
 *
 * <p><b>Spring Security 是什么？</b></p>
 * <pre>
 * Spring Security 是 Spring 生态中的安全框架，提供：
 *   1. 认证（Authentication）：验证用户身份（你是谁？）
 *   2. 授权（Authorization）：验证用户权限（你能做什么？）
 *
 * 默认配置：
 *   - 启用表单登录
 *   - 生成默认登录页面
 *   - 使用内存用户
 *
 * 本项目需要完全自定义，所以禁用默认配置。
 * </pre>
 *
 * <p><b>JWT 认证流程：</b></p>
 * <pre>
 * 请求到达 → SecurityFilterChain 拦截
 *          → JwtAuthenticationFilter（我们的过滤器）
 *            ↓ 有 Token
 *            → 解析 Token → 写入 UserContext → 写入 SecurityContext
 *            ↓ 无 Token 或 Token 无效
 *            → 放行（由后续拦截器或 Controller 判断）
 *          → 授权判断（.requestMatchers().permitAll() 等）
 *          → 到达 Controller
 * </pre>
 *
 * <p><b>为什么关闭 CSRF？</b></p>
 * <pre>
 * CSRF（跨站请求伪造）攻击：攻击者诱导用户点击链接，用户携带 Cookie 发送请求，
 * 服务器误以为是用户自愿操作。
 *
 * 解决方式：
 *   1. Session 认证：使用 CSRF Token（表单中隐藏字段）
 *   2. JWT 认证：Token 存在客户端，服务器不依赖 Cookie，天然免疫 CSRF
 *
 * 本项目使用 JWT，所以关闭 CSRF 保护。
 * </pre>
 */
@Configuration              // 标记为配置类
@EnableWebSecurity        // 启用 Spring Security  Web 安全支持
@RequiredArgsConstructor  // Lombok：自动生成含所有 final 字段的构造函数
public class SecurityConfig {

    private final JwtUtil jwtUtil;

    /**
     * 配置密码编码器
     *
     * <p><b>为什么用 BCrypt？</b></p>
     * <pre>
     * 密码存储绝对不能明文！必须加密。
     *
     * 常见加密方案：
     *   1. MD5：已破解，不推荐
     *   2. SHA-256：可逆（彩虹表），不推荐
     *   3. BCrypt：自动加盐，计算成本高，抗彩虹表，推荐
     *
     * BCrypt 特点：
     *   - 每次加密结果不同（自动加盐）
     *   - 加密速度慢（故意设计，防止暴力破解）
     *   - 无法逆向解密（单向哈希）
     * </pre>
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * 配置认证管理器
     *
     * <p><b>什么是 AuthenticationManager？</b></p>
     * <pre>
     * AuthenticationManager 是 Spring Security 的核心组件，负责：
     *   1. 接收 Authentication 对象（用户名+密码）
     *   2. 调用 AuthenticationProvider 进行认证
     *   3. 返回认证结果（成功则包含用户信息和权限）
     *
     * 本项目中，我们主要通过 JWT 认证，不需要 UsernamePasswordAuthenticationFilter，
     * 但为了兼容性和扩展性，仍然暴露此 Bean。
     * </pre>
     */
    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    /**
     * 配置安全过滤器链
     *
     * <p><b>配置说明：</b></p>
     * <ol>
     *   <li>csrf.disable()：关闭 CSRF 保护（JWT 无状态，不需要）</li>
     *   <li>sessionManagement.STATELESS：不使用 Session，每次请求独立认证</li>
     *   <li>authorizeHttpRequests：配置授权规则</li>
     *   <li>addFilterBefore：在默认过滤器之前插入 JWT 过滤器</li>
     * </ol>
     *
     * @param http HttpSecurity 对象，用于配置安全规则
     * @return 配置好的 SecurityFilterChain
     * @throws Exception 配置异常
     */
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            // 关闭 CSRF 保护
            .csrf(csrf -> csrf.disable())

            // 无状态会话：不使用 Server Session
            .sessionManagement(session ->
                session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

            // 授权规则
            .authorizeHttpRequests(auth -> auth
                // 1. 登录/注册接口：任何人都可以访问（不需要 Token）
                .requestMatchers("/api/user/register", "/api/user/login").permitAll()

                // 2. 商品浏览接口：任何人都可以访问（首页、商品列表、商品详情是公开的）
                .requestMatchers("/api/product/**").permitAll()

                // 3. 管理后台接口：需要 ADMIN 角色
                .requestMatchers("/api/admin/**").hasRole("ADMIN")

                // 4. Swagger 文档：放行，方便开发调试
                .requestMatchers(
                    "/swagger-ui/**",
                    "/swagger-ui.html",
                    "/v3/api-docs/**",
                    "/configuration/ui",
                    "/configuration/security"
                ).permitAll()

                // 5. 其余 /api/** 接口：需要认证（有有效 Token）
                .requestMatchers("/api/**").authenticated()

                // 6. 健康检查等放行
                .requestMatchers("/actuator/**").permitAll()
            )

            // 在 UsernamePasswordAuthenticationFilter 之前插入 JWT 过滤器
            // 原因：UsernamePasswordAuthenticationFilter 处理表单登录，
            //       我们希望在它之前先尝试 JWT 认证
            .addFilterBefore(
                new JwtAuthenticationFilter(jwtUtil),
                UsernamePasswordAuthenticationFilter.class
            );

        return http.build();
    }
}
