package com.sujian.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Caffeine 本地缓存配置 —— P7 二级缓存的第一层。
 *
 * <h3>为什么要有本地缓存？</h3>
 * Redis 虽然快，但本质上仍是网络 IO，一次请求通常耗时 ~1ms；
 * 而 JVM 本地内存是纯内存访问，耗时约 ~0.01ms，快约 100 倍。
 * 对于极端热点数据（如首页商品列表），在 DB → Redis 之前再加一层本地缓存，
 * 可以大幅减少到达 Redis 和 DB 的请求量，是压测降流量的关键手段。
 *
 * <h3>什么是两级缓存？</h3>
 * 读取链路：Caffeine（本地，最快）→ Redis（分布式共享）→ DB（兜底）
 * 写入链路：DB → 失效 Caffeine → 更新 Redis
 * 这样每一层只承担自己的职责，整体延迟最低。
 *
 * <h3>⚠️ 本地缓存的代价：数据不一致窗口更大</h3>
 * 多实例部署时，每个 JVM 实例各自维护一份 Caffeine 缓存，
 * 实例 A 更新数据后，实例 B 的本地缓存不会自动刷新，
 * 直到 expireAfterWrite 超时才会读到新值。
 * 因此本地缓存<strong>只适合"变更频率低"的热点数据</strong>，
 * 例如：首页商品列表、分类树、商品详情（非秒杀场景）。
 * 高频变动的数据（如库存、订单状态）不要放本地缓存。
 *
 * <h3>expireAfterWrite vs expireAfterAccess</h3>
 * <ul>
 *   <li>{@code expireAfterWrite}：从写入时刻起固定过期，适合"写入后数据基本不变"的场景。</li>
 *   <li>{@code expireAfterAccess}：从最后一次访问时刻起滑动过期，热门 key 永远不会过期（ TTL 被不断重置）。</li>
 * </ul>
 * 本配置选用 {@code expireAfterWrite}，因为首页商品列表写入间隔长、固定过期更可控。
 */
@Configuration
public class CaffeineConfig {

    /**
     * 注册 Caffeine 本地缓存 Bean，供 P7 各缓存防护组件共用。
     *
     * 💡 maximumSize(500)：限制总条目数，超出时按 LRU（最近最少使用）淘汰，
     *   防止本地缓存无限膨胀撑爆堆内存。500 是教学示例值，生产环境按实际热点 key 数量调优。
     *
     * 💡 expireAfterWrite(Duration.ofMinutes(5))：写入 5 分钟后强制过期，
     *   保证极端情况下不一致窗口不超过 5 分钟。
     *
     * 💡 recordStats()：开启命中率统计，可通过 CaffeineCache.stats().hitRate() 查询，
     *   便于在监控面板观察缓存有效性，判断是否需要调整容量或 TTL。
     *
     * ⚠️ Cache<String, Object> 的 value 是 Object，使用时务必强转前做 instanceof 检查，
     *   否则 ClassCastException 会直接打穿调用链。
     */
    @Bean
    public Cache<String, Object> caffeineCache() {
        return Caffeine.newBuilder()
                .maximumSize(500)                       // 最多缓存 500 个 key，超出按 LRU 淘汰
                .expireAfterWrite(Duration.ofMinutes(5)) // 写入 5 分钟后过期
                .recordStats()                          // 记录命中率，便于监控
                .build();
    }
}
