package com.sujian.config;

import com.sujian.common.util.UserContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web MVC 配置类
 *
 * <p><b>为什么需要拦截器？</b></p>
 * <pre>
 * Spring Security 的过滤器链在 Security 内部运行，请求结束后不会自动清理 ThreadLocal。
 * 我们需要一个 MVC 拦截器，在请求完成后（afterCompletion）清理 UserContext。
 *
 * 拦截器 vs 过滤器：
 *   - 过滤器（Filter）：Servlet 规范，在 Spring MVC 之前执行
 *   - 拦截器（Interceptor）：Spring MVC 组件，在 Controller 前后执行
 *
 * 本项目中：
 *   过滤器链：JwtAuthenticationFilter → Spring Security → Controller
 *   拦截器：  HandlerInterceptor（afterCompletion 中 clear UserContext）
 * </pre>
 *
 * <p><b>⚠️ 为什么 afterCompletion 中必须 clear()？</b></p>
 * <pre>
 * Tomcat 使用线程池处理请求。线程不会被销毁，而是被复用。
 *
 * 如果不 clear：
 *   请求 A（用户 100）→ UserContext.set(100) → 处理完成 → 线程归还池
 *   请求 B（用户 200）→ 复用同一线程 → UserContext.get() 返回 100 ❌
 *
 * 这就是"用户串号"事故：用户 B 操作了用户 A 的数据！
 * </pre>
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    /**
     * 注册拦截器
     *
     * <p><b>为什么只拦截 /api/**？</b></p>
     * - /api/**：业务接口，需要识别用户身份，必须 clear UserContext
     * - /swagger-ui/**：Swagger 文档，不需要用户身份
     * - 静态资源：不需要用户身份
     *
     * @param registry 拦截器注册表
     */
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request,
                                     HttpServletResponse response,
                                     Object handler) {
                // 请求前：不需要做什么，UserContext 由 JwtAuthenticationFilter 设置
                return true;
            }

            @Override
            public void afterCompletion(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Object handler, Exception ex) {
                // ⚠️ 关键：请求完成后必须清理 UserContext！
                // 这是在请求返回给客户端之后执行的，确保线程可以安全复用
                UserContext.clear();
            }
        }).addPathPatterns("/api/**");  // 只拦截业务接口
    }
}
