package com.sujian.config;

import java.util.List;

import jakarta.annotation.PostConstruct;

import org.springframework.stereotype.Component;

import com.google.common.hash.BloomFilter;
import com.google.common.hash.Funnels;
import com.sujian.module.product.entity.Spu;
import com.sujian.module.product.mapper.SpuMapper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 布隆过滤器配置 — P7 防缓存穿透
 *
 * <p><b>为什么需要布隆过滤器？</b></p>
 * <p>缓存穿透是指：恶意或正常请求中，大量查询<em>不存在</em>的 key。
 * 这种请求永远不会命中缓存，每次都会打到数据库，造成 DB 压力甚至宕机。</p>
 * <p>布隆过滤器是一个高效的数据结构：它能在 O(1) 时间内判断一个元素"绝对不存在"或"可能存在"，
 * 且不需要存储全部数据本身，只需极小的内存空间。</p>
 *
 * <p><b>核心设计决策：</b></p>
 * <ul>
 *   <li>容量 100_000，误判率 0.03（3%）：对于商品ID来说，3% 的误判只是多打一次 DB，完全可接受</li>
 *   <li>只初始化一次（PostConstruct），不随请求动态构建</li>
 *   <li>布隆过滤器只能加不能删——删除后仍可能返回 true，因此删除商品后查 DB 兜底返回 null 即可</li>
 * </ul>
 *
 * <p><b>⚠️ 为什么必须用 Funnels.longFunnel() 而不是 integerFunnel()？</b></p>
 * <p>Guava 的 Funnels.integerFunnel() 会将 long 值截断为 int（只取低 32 位），
 * 导致不同的 long 值产生相同的 hash，从而出现碰撞误判。
 * 例如：1L 和 1L + 2^32 会被 integerFunnel 视为同一个值！
 * 商品 ID 通常超过 int 范围（如雪花算法生成的 id），所以必须用 longFunnel()。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BloomFilterConfig {

    private final SpuMapper spuMapper;

    /**
     * 布隆过滤器实例，用于快速判断商品 ID 是否可能存在
     */
    private BloomFilter<Long> bloomFilter;

    /**
     * 应用启动时初始化布隆过滤器，从数据库加载所有商品 ID
     */
    @PostConstruct
    public void init() {
        // 💡 初始化布隆过滤器：容量10万，误判率3%
        // 根据 Guava 公式，10万条记录 + 3%误判率 大约只需要 ~1MB 内存
        bloomFilter = BloomFilter.create(Funnels.longFunnel(), 100_000L, 0.03);

        // 💡 从数据库加载所有商品 ID 到布隆过滤器
        // ⚠️ 注意：selectList(null) 返回全部记录，数据量大时需考虑分页或增量更新策略
        List<Long> ids = spuMapper.selectList(null).stream().map(Spu::getId).toList();
        ids.forEach(bloomFilter::put);

        log.info("[布隆过滤器] 初始化完成，已加载 {} 个商品ID", ids.size());
    }

    /**
     * 查询前判断商品 ID 是否可能存在
     *
     * @param id 商品 ID
     * @return true 表示"可能存在"（也可能是误判），false 表示"绝对不存在"
     *         若返回 false，可直接返回空结果，无需查询缓存和数据库
     */
    // 💡 这是布隆过滤器的核心用法：先判断、再查缓存、最后才查数据库
    // 对于确定不存在的商品 ID，直接跳过后续所有查询，彻底挡住缓存穿透
    public boolean mightContain(Long id) {
        return bloomFilter != null && bloomFilter.mightContain(id);
    }

    /**
     * 新建商品后，将商品 ID 加入布隆过滤器
     *
     * @param id 新增的商品 ID
     */
    // 💡 布隆过滤器支持"加"操作，但不支持"删"操作
    // 如果商品被删除，布隆过滤器中该 ID 仍存在，mightContain 仍返回 true
    // 此时正常查缓存（null）再查数据库，DB 也查不到，返回 null 即可兜底
    public void add(Long id) {
        if (bloomFilter != null) {
            bloomFilter.put(id);
        }
    }
}
