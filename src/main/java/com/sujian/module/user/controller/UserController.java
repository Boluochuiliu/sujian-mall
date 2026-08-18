package com.sujian.module.user.controller;

import com.sujian.common.result.R;
import com.sujian.common.util.UserContext;
import com.sujian.module.user.dto.LoginRequest;
import com.sujian.module.user.dto.LoginResponse;
import com.sujian.module.user.dto.RegisterRequest;
import com.sujian.module.user.dto.UserInfoVO;
import com.sujian.module.user.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 用户认证控制器
 *
 * <p><b>Controller 层的职责：</b></p>
 * <pre>
 * Controller 只做三件事：
 *   1. 接收 HTTP 请求参数
 *   2. 调用 Service 层处理业务逻辑
 *   3. 返回统一的响应结果
 *
 * ⚠️ Controller 层不应该：
 *   - 包含业务逻辑（如计算价格、校验库存）
 *   - 直接操作数据库
 *   - 处理异常（交给 GlobalExceptionHandler）
 *
 * 遵循"薄 Controller，厚 Service"原则。
 * </pre>
 *
 * <p><b>注解说明：</b></p>
 * <ul>
 *   <li>{@code @RestController} = {@code @Controller} + {@code @ResponseBody}
 *       表示所有方法的返回值直接作为 HTTP 响应体（JSON），而不是视图名称</li>
 *   <li>{@code @RequestMapping("/api/user")} 定义基础路径，所有接口都以 /api/user 开头</li>
 *   <li>{@code @Tag} 和 {@code @Operation} 是 Swagger 注解，用于生成 API 文档</li>
 * </ul>
 */
@RestController              // 标记为 REST 风格控制器
@RequestMapping("/api/user") // 所有接口路径前缀
@RequiredArgsConstructor     // Lombok：自动生成含 final 字段的构造函数
@Tag(name = "用户认证", description = "注册、登录、获取用户信息")  // Swagger 分组标签
public class UserController {

    private final UserService userService;  // 注入 Service 层

    /**
     * 用户注册接口
     *
     * <p><b>请求示例：</b></p>
     * <pre>
     * POST /api/user/register
     * Content-Type: application/json
     *
     * {
     *   "username": "zhangsan",
     *   "password": "123456"
     * }
     * </pre>
     *
     * <p><b>响应示例：</b></p>
     * <pre>
     * {
     *   "code": 200,
     *   "message": "success",
     *   "data": null
     * }
     * </pre>
     *
     * <p><b>业务逻辑（在 UserServiceImpl 中）：</b></p>
     * <ol>
     *   <li>检查用户名是否已存在</li>
     *   <li>密码 BCrypt 加密</li>
     *   <li>插入用户表，role 固定为 USER，level_code 固定为 REGULAR</li>
     * </ol>
     *
     * <p><b>为什么用 @Valid？</b></p>
     * @Valid 触发 JSR-303 参数校验，RegisterRequest 上的 @NotBlank、@Size 注解会生效。
     * 校验失败会抛出 MethodArgumentNotValidException，由 GlobalExceptionHandler 捕获处理。
     *
     * @param request 注册请求（包含 username 和 password）
     * @return 统一响应
     */
    @PostMapping("/register")
    @Operation(summary = "用户注册", description = "注册新账号，密码 BCrypt 加密，初始角色为 USER")
    public R<Void> register(@Valid @RequestBody RegisterRequest request) {
        userService.register(request);  // 调用 Service 层
        return R.ok();                  // 返回成功响应
    }

    /**
     * 用户登录接口
     *
     * <p><b>请求示例：</b></p>
     * <pre>
     * POST /api/user/login
     * Content-Type: application/json
     *
     * {
     *   "username": "zhangsan",
     *   "password": "123456"
     * }
     * </pre>
     *
     * <p><b>响应示例：</b></p>
     * <pre>
     * {
     *   "code": 200,
     *   "message": "success",
     *   "data": {
     *     "token": "eyJhbGciOiJIUzI1NiJ9...",
     *     "userId": 1,
     *     "levelCode": "REGULAR",
     *     "role": "USER"
     *   }
     * }
     * </pre>
     *
     * <p><b>Token 的使用方式：</b></p>
     * <pre>
     * 前端登录后，将 token 保存到 localStorage：
     *   localStorage.setItem("token", response.data.token);
     *
     * 后续请求在 Header 中携带：
     *   Authorization: Bearer eyJhbGciOiJIUzI1NiJ9...
     * </pre>
     *
     * @param request 登录请求
     * @return 包含 Token 和用户信息的响应
     */
    @PostMapping("/login")
    @Operation(summary = "用户登录", description = "验证用户名密码，返回 JWT Token")
    public R<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return R.ok(userService.login(request));
    }

    /**
     * 获取当前用户信息接口
     *
     * <p><b>请求示例：</b></p>
     * <pre>
     * GET /api/user/info
     * Authorization: Bearer eyJhbGciOiJIUzI1NiJ9...
     * </pre>
     *
     * <p><b>响应示例：</b></p>
     * <pre>
     * {
     *   "code": 200,
     *   "message": "success",
     *   "data": {
     *     "id": 1,
     *     "username": "zhangsan",
     *     "levelCode": "REGULAR",
     *     "levelName": "普通会员",
     *     "discount": 1.00,
     *     "pointsBalance": 0,
     *     "role": "USER"
     *   }
     * }
     * </pre>
     *
     * <p><b>如何获取 userId？</b></p>
     * <pre>
     * 流程：
     *   1. 请求到达 JwtAuthenticationFilter
     *   2. Filter 解析 Token，提取 userId
     *   3. userId 写入 UserContext（ThreadLocal）
     *   4. Controller 调用 UserContext.get() 获取 userId
     *   5. 传入 Service 层查询用户信息
     *
     * 优点：Controller 不需要从请求中手动解析 Token
     * </pre>
     *
     * <p><b>为什么不需要 @RequestBody？</b></p>
     * GET 请求的参数在 URL 中，不在请求体里，所以不需要 @RequestBody。
     * userId 从 UserContext 获取，也不是请求参数。
     *
     * @return 用户信息
     */
    @GetMapping("/info")
    @Operation(summary = "获取当前用户信息", description = "从 JWT Token 中解析 userId，返回用户详细信息")
    public R<UserInfoVO> getUserInfo() {
        // 从 UserContext 获取当前登录用户的 ID
        // 这个 userId 是 JwtAuthenticationFilter 解析 Token 后写入的
        Long userId = UserContext.get();

        // 调用 Service 层查询用户详细信息
        return R.ok(userService.getUserInfo(userId));
    }
}
