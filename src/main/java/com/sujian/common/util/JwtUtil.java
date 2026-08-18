package com.sujian.common.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 工具类
 *
 * <p><b>什么是 JWT？</b></p>
 * <pre>
 * JWT（JSON Web Token）是一种轻量级的身份认证方案，由三部分组成：
 *   Header（头部）：算法类型，如 {"alg": "HS256"}
 *   Payload（载荷）：用户信息，如 {"sub": "123", "role": "USER"}
 *   Signature（签名）：用密钥对前两部分加密，防止篡改
 *
 * 格式：Header.Payload.Signature（用点分隔的字符串）
 * 示例：eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjMifQ.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQsW
 * </pre>
 *
 * <p><b>为什么用 JWT 而不是 Session？</b></p>
 * <table border="1">
 *   <tr><th>对比项</th><th>Session</th><th>JWT</th></tr>
 *   <tr><td>存储位置</td><td>服务器内存/数据库</td><td>客户端（浏览器 localStorage）</td></tr>
 *   <tr><td>并发扩展</td><td>需要共享 Session（Redis）</td><td>无状态，天然支持分布式</td></tr>
 *   <tr><td>跨域</td><td>有跨域问题</td><td>无跨域问题</td></tr>
 *   <tr><td>作废</td><td>服务器删除即可</td><td>需要等过期或维护黑名单</td></tr>
 * </table>
 *
 * <p><b>本项目的 JWT 设计：</b></p>
 * <ul>
 *   <li>算法：HS256（HMAC-SHA256），对称加密，密钥必须 ≥ 256 bit（32 字节）</li>
 *   <li>有效期：7 天（EXPIRE_MS = 7 * 24 * 60 * 60 * 1000）</li>
 *   <li>Payload 存储：userId（subject）、username、role</li>
 *   <li>注意：JWT 中不存密码！只存非敏感身份信息</li>
 * </ul>
 *
 * <p><b>jjwt 0.13.0 API 说明：</b></p>
 * <pre>
 * 旧版（0.9.x，已废弃）：
 *   Jwts.builder().setSubject().signWith(SignatureAlgorithm.HS256, key)
 *
 * 新版（0.12+/0.13.x，当前使用）：
 *   Jwts.builder().subject().signWith(key)  // 自动推断 HS256
 *   Jwts.parser().verifyWith(key).build().parseSignedClaims(token)
 *
 * 为什么要升级？因为旧版 API 有安全漏洞，新版修复并简化了用法
 * </pre>
 *
 * @see JwtAuthenticationFilter JWT 过滤器，在请求到达 Controller 之前解析 Token
 */
@Component  // Spring 容器管理此 Bean，其他类可以通过 @Autowired 或构造器注入使用
public class JwtUtil {

    /**
     * 密钥字符串
     *
     * <p><b>为什么密钥要有这么长？</b></p>
     * HS256 算法要求密钥至少 256 bit（32 字节）。
     * 我们用 64 个字符的字符串，转换为 UTF-8 字节后远超过 32 字节，满足安全要求。
     *
     * <p><b>生产环境建议：</b></p>
     * 不要硬编码在代码里！应该从环境变量或配置中心读取：
     *   private static final String SECRET = System.getenv("JWT_SECRET");
     */
    private static final String SECRET = "sujian_mall_secret_key_should_be_at_least_256_bits_long_enough_for_hs256";

    /**
     * Token 有效期：7 天（单位：毫秒）
     *
     * <p>计算过程：</p>
     * <pre>
     * 7 天 × 24 小时 × 60 分钟 × 60 秒 × 1000 毫秒 = 604,800,000 毫秒
     * 写法 7L 是为了让 Java 用 long 类型计算，避免 int 溢出
     * </pre>
     */
    private static final long EXPIRE_MS = 7L * 24 * 60 * 60 * 1000;

    /**
     * 从密钥字符串生成 SecretKey 对象
     *
     * <p><b>为什么需要这一步？</b></p>
     * jjwt 的 API 要求传入 javax.crypto.SecretKey 类型，而不是 String。
     * Keys.hmacShaKeyFor() 把字符串转换为符合 HS256 算法要求的密钥对象。
     */
    private SecretKey getKey() {
        return Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 生成 JWT Token
     *
     * <p><b>生成过程（四步）：</b></p>
     * <pre>
     * 1. Jwts.builder()          → 创建构建器
     * 2. .subject(userId)        → 设置主题（唯一标识，通常是 userId）
     * 3. .claim("role", role)    → 添加自定义字段（角色、权限等）
     * 4. .issuedAt + .expiration → 设置有效期
     * 5. .signWith(key)          → 用密钥签名，生成第三部分 Signature
     * 6. .compact()              → 将三部分用点拼接成字符串
     * </pre>
     *
     * <p><b>为什么只存 userId 不存 username？</b></p>
     * subject 字段是 JWT 标准字段，专门用来存唯一标识符（用户 ID）。
     * username 和 role 放在 claim 里作为扩展字段，方便后续鉴权使用。
     *
     * @param userId   用户 ID（用于解析时定位用户）
     * @param username 用户名（展示用）
     * @param role     角色（USER / ADMIN，用于权限判断）
     * @return JWT Token 字符串
     */
    public String generate(Long userId, String username, String role) {
        return Jwts.builder()
                .subject(String.valueOf(userId))      // 设置主题：用户 ID
                .claim("username", username)          // 添加自定义字段：用户名
                .claim("role", role)                  // 添加自定义字段：角色
                .issuedAt(new Date())                 // 签发时间：现在
                .expiration(new Date(System.currentTimeMillis() + EXPIRE_MS))  // 过期时间：7天后
                .signWith(getKey())                   // 用密钥签名
                .compact();                           // 生成最终 Token 字符串
    }

    /**
     * 解析 Token，提取 userId
     *
     * <p><b>解析过程（五步）：</b></p>
     * <pre>
     * 1. Jwts.parser()          → 创建解析器
     * 2. .verifyWith(key)       → 设置验证密钥（防止 Token 被篡改）
     * 3. .build()               → 构建解析器实例
     * 4. .parseSignedClaims()   → 解析并验证签名，返回 SignedClaims 对象
     * 5. .getPayload().getSubject() → 从载荷中提取 subject（userId）
     * </pre>
     *
     * <p><b>如果 Token 无效会怎样？</b></p>
     * - 过期：抛出 ExpiredJwtException
     * - 签名错误：抛出 SignatureException
     * - 格式错误：抛出 MalformedJwtException
     *
     * <p><b>为什么要用 Long.parseLong() 包装？</b></p>
     * getSubject() 返回的是 String 类型（JWT 标准规定 subject 是字符串），
     * 但我们的 userId 是 Long 类型，所以需要手动转换。
     *
     * @param token JWT Token 字符串
     * @return 用户 ID
     */
    public Long parseUserId(String token) {
        return Long.parseLong(Jwts.parser()
                .verifyWith(getKey())                    // 用密钥验证签名
                .build()
                .parseSignedClaims(token)                // 解析并验证
                .getPayload()                            // 获取载荷（Claims）
                .getSubject());                          // 提取 subject（userId）
    }

    /**
     * 解析 Token，提取 role
     *
     * <p><b>为什么需要这个方法？</b></p>
     * Spring Security 的 hasRole() 方法需要知道当前用户的角色。
     * 我们在 JwtAuthenticationFilter 中调用此方法，把 role 写入 SecurityContext。
     *
     * <p><b>get("role", String.class) 的作用：</b></p>
     * 第一个参数是 claim 的键名，第二个参数是指定返回类型（泛型安全）。
     * 如果不指定类型，返回的是 Object，需要手动转型。
     *
     * @param token JWT Token 字符串
     * @return 角色（"USER" 或 "ADMIN"）
     */
    public String parseRole(String token) {
        return Jwts.parser()
                .verifyWith(getKey())
                .build()
                .parseSignedClaims(token)
                .getPayload()
                .get("role", String.class);  // 指定返回类型为 String
    }

    /**
     * 验证 Token 是否有效
     *
     * <p><b>这个方法的用途：</b></p>
     * JwtAuthenticationFilter 在每次请求时先调用 validate()，
     * 如果返回 false（Token 过期或签名错误），就不解析、不写 UserContext，
     * 让请求继续走（后续由 Spring Security 返回 401）。
     *
     * <p><b>为什么用 try-catch？</b></p>
     * parseUserId() 在 Token 无效时会抛异常，我们捕获后返回 false，
     * 避免异常向上传播导致请求失败。
     *
     * @param token JWT Token 字符串
     * @return true 有效，false 无效（过期、签名错误、格式错误等）
     */
    public boolean validate(String token) {
        try {
            parseUserId(token);  // 尝试解析，如果异常说明 Token 无效
            return true;
        } catch (Exception e) {
            return false;  // 任何异常都视为 Token 无效
        }
    }
}
