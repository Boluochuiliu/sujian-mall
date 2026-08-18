package com.sujian.auth.filter;

import com.sujian.common.util.JwtUtil;
import com.sujian.common.util.UserContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * JWT 认证过滤器
 *
 * <p>作用：从 HTTP Header 中读取 Token，验证后：
 * 1. 将 userId 写入 UserContext（供业务层使用）
 * 2. 将 userId + role 写入 Spring Security 的 SecurityContext（供 hasRole 鉴权使用）</p>
 *
 * <p>注意：此类不由 @Component 管理，由 SecurityConfig 通过构造函数创建单例，
 * 确保整个应用中只有一个过滤器实例，避免 ThreadLocal 状态混乱。</p>
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtUtil jwtUtil;

    private static final String TOKEN_HEADER = "Authorization";
    private static final String TOKEN_PREFIX = "Bearer ";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String token = request.getHeader(TOKEN_HEADER);

        if (token != null && token.startsWith(TOKEN_PREFIX)) {
            String jwt = token.substring(TOKEN_PREFIX.length());
            if (jwtUtil.validate(jwt)) {
                Long userId = jwtUtil.parseUserId(jwt);
                String role = jwtUtil.parseRole(jwt);

                // 写入 UserContext（供业务层通过 UserContext.get() 获取）
                UserContext.set(userId);

                // ✅ 关键修复：将认证信息写入 Spring Security 的 SecurityContext
                // 否则 Spring Security 的 authenticated() 检查会认为用户未登录，
                // 导致所有 /api/** 接口返回 403
                List<SimpleGrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(userId, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        }

        chain.doFilter(request, response);
    }
}
