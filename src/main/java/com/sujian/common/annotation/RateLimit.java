package com.sujian.common.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 方法级限流注解 — 配合 P7 Redisson 全局限流切面使用。
 *
 * <h3>💡 为什么用注解+AOP，而不是在每个方法里手写限流？</h3>
 * <ul>
 *   <li><b>声明式</b>：业务方法只关注核心逻辑，限流策略以注解形式"挂"在方法上，读代码时一目了然。</li>
 *   <li><b>可复用</b>：同一个注解可以加在任意 Controller 方法上，不用重复写 RedissonRateLimiter 的调用代码。</li>
 *   <li><b>与业务解耦</b>：限流属于横切关注点（Cross-Cutting Concern），用 AOP 统一处理，避免业务代码里混杂缓存/锁/限流逻辑。</li>
 * </ul>
 *
 * <h3>💡 为什么 @Retention(RetentionPolicy.RUNTIME)？</h3>
 * <p>切面（Aspect）需要在<span style="font-weight:bold">运行期</span>通过反射读取方法上的注解，
 * 才能决定是否触发限流。如果设置为 CLASS 或 SOURCE，JVM 运行时根本看不到这个注解，AOP 就失效了。</p>
 *
 * <h3>💡 key 字段的含义</h3>
 * <p>key 是限流维度，例如 "spu:detail"、"order:create"。
 * Redisson 会以 key 为前缀在 Redis 中存储令牌桶状态，
 * 不同 key 对应独立的限流器，互不干扰。</p>
 */
@Target(ElementType.METHOD)        // 只能标注在方法上
@Retention(RetentionPolicy.RUNTIME) // 运行期可见，供 AOP 反射读取
@Documented                        // 生成 Javadoc 时包含此注解
public @interface RateLimit {

    /**
     * 限流维度 key。
     * <p>不同 key 在 Redis 中对应不同的令牌桶，互相独立。</p>
     * <p>示例值："spu:detail"、"order:create"、"coupon:grab"</p>
     */
    String key();

    /**
     * 每秒允许的请求数（QPS）。
     * <p>默认 50，可通过注解覆盖。</p>
     * ⚠️ QPS 不是令牌桶容量，而是令牌补充速率（tokens per second）。
     * Redisson RateLimiter 底层用漏桶算法，超出速率的请求直接拒绝。
     */
    double qps() default 50;
}
