package com.sujian.common.util;

/**
 * 用户上下文（ThreadLocal 工具类）
 *
 * <p><b>什么是 ThreadLocal？</b></p>
 * <pre>
 * ThreadLocal 是 Java 提供的一个工具类，它的作用是：
 *   "为每个线程提供独立的变量副本"
 *
 * 举个例子：
 *   线程 A 调用 UserContext.set(100L) → 线程 A 的 holder 值是 100
 *   线程 B 调用 UserContext.set(200L) → 线程 B 的 holder 值是 200
 *   线程 A 调用 UserContext.get()    → 返回 100（不受线程 B 影响）
 *
 * 如果没有 ThreadLocal，我们只能在方法参数里传递 userId：
 *   userService.getUserInfo(userId) → 每个方法都要加 userId 参数
 * 用了 ThreadLocal 后，任何地方都可以直接调用 UserContext.get()
 * </pre>
 *
 * <p><b>本项目中的使用场景：</b></p>
 * <pre>
 * 请求流程：
 *   HTTP 请求 → JwtAuthenticationFilter（解析 Token）→ UserContext.set(userId)
 *                                         ↓
 *   UserController.getUserInfo() → UserContext.get() 获取 userId
 *   OrderController.createOrder() → UserContext.get() 获取 userId
 *   ...
 * </pre>
 *
 * <p><b>⚠️ 为什么必须有 clear()？</b></p>
 * <pre>
 * Tomcat 使用线程池处理请求（默认 200 个线程）。
 * 线程不会被销毁，而是被复用。
 *
 * 如果没有 clear()：
 *   请求 A（用户 100）→ set(100) → 处理完成 → 线程归还池
 *   请求 B（用户 200）→ 复用同一线程 → get() 返回 100 ❌ 用户串号！
 *
 * 这就是著名的"ThreadLocal 内存泄漏"问题，后果是：
 *   用户 A 看到了用户 B 的数据，或者用户 B 操作了用户 A 的订单
 * </pre>
 *
 * <p><b>clear() 在哪里调用？</b></p>
 * 在 WebMvcInterceptor.afterCompletion() 中调用，这个方法在请求完成后执行，
 * 确保每个请求结束后都清理 ThreadLocal，不留残留数据。
 *
 * @see JwtAuthenticationFilter 在过滤器中调用 set()
 * @see WebMvcConfig 拦截器配置中调用 clear()
 */
public class UserContext {

    /**
     * ThreadLocal 容器
     *
     * <p><b>为什么用 Long 而不是 int？</b></p>
     * 数据库主键通常是 BIGINT（Long），避免整数溢出。
     * 虽然 int 最大 21 亿，但用户数可能超过这个限制。
     */
    private static final ThreadLocal<Long> HOLDER = new ThreadLocal<>();

    /**
     * 设置当前线程的用户 ID
     *
     * <p><b>调用时机：</b></p>
     * 由 JwtAuthenticationFilter 在请求开始时调用，
     * 此时 Token 已经解析成功，userId 已知。
     *
     * @param userId 当前登录用户的 ID
     */
    public static void set(Long userId) {
        HOLDER.set(userId);
    }

    /**
     * 获取当前线程的用户 ID
     *
     * <p><b>返回值说明：</b></p>
     * - 正常情况：返回已设置的 userId（Long 对象）
     * - 未设置情况：返回 null（比如未登录的请求）
     *
     * <p><b>为什么可能返回 null？</b></p>
     * 有些接口（如登录、注册）不需要登录，请求经过过滤器时没有 Token，
     * 就不会调用 set()，所以 get() 返回 null。
     * 调用方需要判断 null 情况。
     *
     * @return 当前用户的 ID，未登录时为 null
     */
    public static Long get() {
        return HOLDER.get();
    }

    /**
     * 清空当前线程的用户 ID
     *
     * <p><b>为什么必须调用？</b></p>
     * 见类注释中的"为什么必须有 clear()"部分。
     * 这是防止用户串号的关键操作，绝对不能遗漏。
     *
     * <p><b>remove() vs clear()：</b></p>
     * ThreadLocal 没有 clear() 方法，只有 remove()。
     * 这里封装成 clear() 是为了语义更清晰，表示"清空上下文"。
     */
    public static void clear() {
        HOLDER.remove();  // 移除当前线程的副本，释放内存
    }
}
