package com.sujian.common.constant;

/**
 * Redis Key 常量接口
 *
 * <p><b>为什么 Redis Key 要统一管理？</b></p>
 * <pre>
 * 错误做法（魔法字符串）：
 *   redisTemplate.opsForHash().get("cart:" + userId, String.valueOf(skuId));
 *   redisTemplate.opsForValue().get("seckill:stock:" + activityId);
 *
 * 正确做法（常量接口）：
 *   redisTemplate.opsForHash().get(RedisKey.CART_PREFIX + userId, String.valueOf(skuId));
 *
 * 原因：
 *   1. 避免拼写错误（"cart" vs "Cart" vs "CART"）
 *   2. 统一前缀，方便在 Redis 中按前缀搜索（KEYS cart:*）
 *   3. 集中维护，Key 命名规范变更时只改一处
 * </pre>
 *
 * <p><b>Redis Key 命名规范：</b></p>
 * <pre>
 * 格式：模块:功能:标识
 * 示例：
 *   cart:123          → 用户 123 的购物车
 *   seckill:stock:456 → 活动 456 的秒杀库存
 *   points:balance:789 → 用户 789 的积分余额
 *
 * 为什么要加前缀？
 *   Redis 是扁平结构，所有 Key 在一个命名空间里。
 *   加了前缀后，可以通过 KEYS 命令批量查找：
 *     KEYS cart:*      → 找到所有购物车 Key
 *     KEYS seckill:*   → 找到所有秒杀相关 Key
 * </pre>
 *
 * <p><b>Key 的数据类型说明：</b></p>
 * <ul>
 *   <li>String：最简单，存单个值，如库存数量、积分余额</li>
 *   <li>Hash：存对象，field 是子键，value 是子值，如购物车</li>
 *   <li>Set：无序集合，去重，如已购用户列表</li>
 *   <li>List：有序列表，如消息队列</li>
 * </ul>
 */
public interface RedisKey {

    // ==================== 购物车 ====================

    /**
     * 购物车 Key 前缀
     * 完整 Key：cart:{userId}
     * 数据类型：Hash
     * field：skuId
     * value：CartItemVO（JSON 字符串，包含 skuId、spuId、name、image、price、quantity）
     */
    String CART_PREFIX = "cart:";

    // ==================== 秒杀 ====================

    /**
     * 秒杀库存 Key 前缀
     * 完整 Key：seckill:stock:{activityId}
     * 数据类型：String
     * 值：剩余可抢库存数量
     */
    String SECKILL_STOCK_PREFIX = "seckill:stock:";

    /**
     * 秒杀已购用户 Key 前缀
     * 完整 Key：seckill:user:{activityId}
     * 数据类型：Set
     * 成员：userId（防止同一用户重复购买）
     */
    String SECKILL_USER_PREFIX = "seckill:user:";

    /**
     * 秒杀活动信息 Key 前缀
     * 完整 Key：seckill:activity:{activityId}
     * 数据类型：String（JSON）
     * 值：SeckillActivity 对象序列化后的 JSON
     */
    String SECKILL_ACT_PREFIX = "seckill:activity:";

    // ==================== 优惠券 ====================

    /**
     * 优惠券限量库存 Key 前缀
     * 完整 Key：coupon:flash:{couponId}
     * 数据类型：String
     * 值：剩余可抢数量（每场独立，预热时重置）
     */
    String COUPON_FLASH_PREFIX = "coupon:flash:";

    /**
     * 优惠券已领用户 Key 前缀
     * 完整 Key：coupon:flash:user:{couponId}:{yyyyMMddHH}
     * 数据类型：Set
     * 成员：userId
     * 注意：Key 中携带场次（11点场/20点场），避免同一天两场互相影响
     */
    String COUPON_FLASH_USER_PREFIX = "coupon:flash:user:";

    /**
     * 优惠券预热标记 Key 前缀
     * 完整 Key：coupon:flash:warm:{yyyyMMddHH}
     * 数据类型：Set
     * 成员：couponId（记录哪些券已经预热过）
     */
    String COUPON_FLASH_WARM_PREFIX = "coupon:flash:warm:";

    // ==================== 积分 ====================

    /**
     * 积分余额缓存 Key 前缀
     * 完整 Key：points:balance:{userId}
     * 数据类型：String
     * 值：积分余额（只读缓存，写操作以 DB 为准）
     */
    String POINTS_BALANCE_PREFIX = "points:balance:";

    // ==================== 缓存防护 ====================

    /**
     * 缓存互斥锁 Key 前缀
     * 完整 Key：cache:lock:{cacheKey}
     * 数据类型：String
     * 作用：热点 Key 过期时，用 SETNX 加锁，只有一个线程查 DB，其他线程等待重试
     */
    String CACHE_LOCK_PREFIX = "cache:lock:";

    /**
     * SPU 缓存 Key 前缀
     * 完整 Key：cache:spu:{spuId}
     * 数据类型：String（JSON）
     * 值：SpuDetailVO 序列化后的 JSON
     */
    String CACHE_SPU_PREFIX = "cache:spu:";

    // ==================== 库存回滚幂等 ====================

    /**
     * 库存回滚幂等标记 Key 前缀
     * 完整 Key：order:rollback:{orderId}
     * 数据类型：String
     * 作用：SETNX 设置，TTL 24小时，确保同一订单只回滚一次库存
     * 场景：订单超时取消和用户主动取消可能并发，用此 Key 防重复回滚
     */
    String ORDER_ROLLBACK_PREFIX = "order:rollback:";

    // ==================== 限流 ====================

    /**
     * 秒杀接口限流 Key 前缀
     * 完整 Key：seckill:rate:{activityId}
     * 数据类型：Redisson RateLimiter
     * 作用：单机 QPS 限制，防止秒杀接口被打爆
     */
    String RATE_LIMIT_PREFIX = "seckill:rate:";
}
