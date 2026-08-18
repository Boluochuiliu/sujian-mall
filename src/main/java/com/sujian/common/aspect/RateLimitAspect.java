package com.sujian.common.aspect;

import com.sujian.common.annotation.RateLimit;
import com.sujian.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.redisson.api.RateIntervalUnit;
import org.redisson.api.RateType;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * 全局限流 AOP 切面（P7 Redisson RateLimiter）
 *
 * <p><b>AOP 是什么？</b>
 * 面向切面编程（Aspect-Oriented Programming），核心思想是把"横切关注点"从业务逻辑中分离出来。
 * 比如限流、日志、事务这些功能，不关心业务本身，但需要在很多方法上统一加上——这就是"切面"。
 * Spring AOP 通过代理实现：Spring 在运行时动态生成目标对象的代理，调用被代理方法时先执行切面逻辑，
 * 再放行到原始方法。@Around 是最强大的通知类型，可以在方法执行前后都插入逻辑。
 *
 * <p><b>@annotation(rateLimit) 切入点写法：</b>
 * 这是"基于注解的切入点"，意思是：拦截所有标注了 @RateLimit 的方法。
 * Spring AOP 会把注解实例作为参数注入到通知方法中（这里就是 RateLimit rateLimit），
 * 这样切面可以读取注解上的属性（key、qps）来动态配置限流行为，而不是写死逻辑。
 *
 * <p><b>为什么用 Redisson RateLimiter 而不是本地限流？</b>
 * 本地限流（如 Java 的 Semaphore 或 Guava RateLimiter）是在 JVM 内存中维护计数器，
 * 多实例部署时每个节点独立计数，实际通过系统的请求量 = 单实例上限 × 实例数，
 * 相当于把限流阈值悄悄放大了 N 倍，失去限流意义。
 * Redisson RateLimiter 基于 Redis 分布式锁，所有实例共享同一个计数器，保证全局限流准确。
 *
 * <p><b>RateType.OVERALL 的含义：</b>
 * 全局限流模式，不限定是哪个客户端发起的请求，只统计总 QPS。
 * 与之相对的是 RateType.CLIENT，会按调用者的 IP 分别限流（常用于防刷）。
 * 商城接口一般用 OVERALL 就够了，防止整体打爆服务。
 *
 * @author sujian
 * @see RateLimit
 * @see org.redisson.api.RRateLimiter
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class RateLimitAspect {

    private final RedissonClient redissonClient;

    /**
     * 环绕通知：拦截所有标注了 @RateLimit 的方法，在方法执行前进行令牌判断
     *
     * @param pjp       ProceedingJoinPoint，用于调用原始方法（pjp.proceed()）
     * @param rateLimit 被拦截方法上的 @RateLimit 注解实例，可读取其属性
     */
    @Around("@annotation(rateLimit)")
    public Object around(ProceedingJoinPoint pjp, RateLimit rateLimit) throws Throwable {
        // 限流器 key 加 "rate:limit:" 前缀，避免与其他业务 key 冲突
        RRateLimiter limiter = redissonClient.getRateLimiter("rate:limit:" + rateLimit.key());
        // 💡 trySetRate 幂等：只在第一次调用时创建限流器并配置速率；
        // 后续重复调用不会重置已配置的速率，保证配置一致性
        // ⚠️ Redisson 4.x 的 rate 参数是 long 类型，注解里的 double qps 需强转（支持 0.5 这种小数速率）
        limiter.trySetRate(RateType.OVERALL, (long) rateLimit.qps(), 1, RateIntervalUnit.SECONDS);
        // 尝试获取 1 个令牌，拿不到说明该时间窗口内 QPS 已达上限
        if (!limiter.tryAcquire(1)) {
            log.warn("[限流] 触发限流 key={}, qps={}", rateLimit.key(), rateLimit.qps());
            throw new BizException("请求过于频繁，请稍后再试");
        }
        return pjp.proceed();
    }
}
