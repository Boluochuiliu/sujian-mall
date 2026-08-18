package com.sujian.common.exception;

import com.sujian.common.result.R;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 全局异常处理器
 *
 * <p><b>为什么需要它？</b></p>
 * <pre>
 * 假设没有全局异常处理器，每个 Controller 方法都要写 try-catch：
 *   try { ... } catch (BizException e) { return R.fail(e.getMessage()); }
 *   try { ... } catch (Exception e) { log.error(...); return R.fail("系统错误"); }
 *
 * 这样每个方法都要重复同样的代码，而且万一漏写了，异常就会直接抛出，
 * 前端看到一堆堆栈信息，非常不友好。
 *
 * GlobalExceptionHandler 的作用是：统一拦截所有 Controller 抛出的异常，
 * 根据异常类型返回统一的 JSON 格式，让 Controller 保持干净。
 * </pre>
 *
 * <p><b>工作原理（注解驱动）：</b></p>
 * <ul>
 *   <li>{@code @RestControllerAdvice}：Spring 的 AOP 机制，拦截所有 @RestController 的异常</li>
 *   <li>{@code @ExceptionHandler(BizException.class)}：当方法抛出 BizException 时，执行此方法</li>
 *   <li>优先级规则：越具体的异常类优先级越高（BizException > Exception）</li>
 * </ul>
 *
 * <p><b>匹配优先级（从具体到一般）：</b></p>
 * <ol>
 *   <li>BizException → 业务逻辑错误（参数校验失败、库存不足等）</li>
 *   <li>AccessDeniedException → 权限不足（已登录但没有管理员权限）</li>
 *   <li>BadCredentialsException → 认证失败（用户名或密码错误）</li>
 *   <li>MethodArgumentNotValidException → 参数校验失败（@Valid 注解触发）</li>
 *   <li>Exception → 兜底，捕获所有未处理的异常</li>
 * </ol>
 *
 * @see BizException 业务异常类
 * @see R 统一响应封装
 */
@Slf4j              // Lombok：自动生成 log 字段（Logger），用于打印日志
@RestControllerAdvice  // Spring MVC 注解：全局异常处理器，拦截所有 Controller 的异常
public class GlobalExceptionHandler {

    /**
     * 处理业务异常
     *
     * <p>业务异常是我们自己 throw 出来的，比如：
     *   throw new BizException("用户名已存在");
     *   throw new BizException(403, "权限不足");
     *
     * <p>为什么要单独处理？
     * 因为业务异常不需要打印完整堆栈（那不是 bug，是预期内的错误），
     * 用 warn 级别日志即可，避免日志污染。
     *
     * @param e 业务异常对象
     * @return 统一的失败响应
     */
    @ExceptionHandler(BizException.class)
    @ResponseStatus(HttpStatus.OK)  // 业务错误仍然返回 HTTP 200，通过 code 字段区分
    public R<Void> handleBizException(BizException e) {
        // warn 级别：业务异常不需要 ERROR 级别，以免日志过多
        log.warn("业务异常 [code={}]: {}", e.getCode(), e.getMessage());
        return R.fail(e.getCode(), e.getMessage());
    }

    /**
     * 处理权限不足异常
     *
     * <p>什么时候触发？
     * 用户已登录（有 JWT Token），但访问了需要管理员权限的接口（如 /api/admin/**）。
     * Spring Security 检测到当前用户没有 ROLE_ADMIN，就抛出此异常。
     *
     * @param e 权限异常对象
     * @return 403 响应
     */
    @ExceptionHandler(AccessDeniedException.class)
    public R<Void> handleAccessDenied(AccessDeniedException e) {
        return R.fail(403, "权限不足，需要管理员权限");
    }

    /**
     * 处理认证失败异常
     *
     * <p>什么时候触发？
     * 用户登录时用户名或密码错误，Spring Security 内部会抛出此异常。
     * 我们在登录接口没有 catch 它，让它冒泡到全局处理器统一处理。
     *
     * @param e 认证异常对象
     * @return 401 响应
     */
    @ExceptionHandler(BadCredentialsException.class)
    public R<Void> handleBadCredentials(BadCredentialsException e) {
        return R.fail(401, "用户名或密码错误");
    }

    /**
     * 处理参数校验失败异常
     *
     * <p>什么时候触发？
     * Controller 方法参数加了 {@code @Valid} 注解，Spring 会自动校验 DTO 上的约束注解
     * （如 @NotBlank、@Size），校验失败就抛 MethodArgumentNotValidException。
     *
     * <p>为什么单独处理？
     * 这个异常的 getMessage() 返回的是一堆技术细节，不适合直接给前端看。
     * 我们要提取第一个校验错误信息，返回给用户。
     *
     * @param e 参数校验异常对象
     * @return 400 响应，包含第一个错误信息
     */
    @ExceptionHandler(org.springframework.web.bind.MethodArgumentNotValidException.class)
    public R<Void> handleValidation(org.springframework.web.bind.MethodArgumentNotValidException e) {
        // 提取第一个字段的校验错误信息
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + fe.getDefaultMessage())
                .findFirst()
                .orElse("参数校验失败");
        return R.fail(400, msg);
    }

    /**
     * 兜底异常处理
     *
     * <p>为什么要兜底？
     * 即使上面的处理器都没匹配到，总不能让异常直接抛出去让前端看到堆栈信息。
     * 这里记录 ERROR 级别日志（方便排查问题），返回通用错误提示给前端。
     *
     * @param e 未处理的异常对象
     * @return 500 响应
     */
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public R<Void> handleException(Exception e) {
        // ERROR 级别：这才是真正的程序 bug，需要运维关注
        log.error("系统异常", e);
        return R.fail(500, "系统繁忙，请稍后重试");
    }
}
