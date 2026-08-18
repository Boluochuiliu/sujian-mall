package com.sujian.module.product.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.sujian.common.exception.BizException;
import com.sujian.config.BloomFilterConfig;
import com.sujian.module.product.dto.SpuCreateRequest;
import com.sujian.module.product.dto.SpuDetailVO;
import com.sujian.module.product.dto.SpuPageVO;
import com.sujian.module.product.entity.Spu;
import com.sujian.module.product.entity.Sku;
import com.sujian.module.product.es.EsSyncProducer;
import com.sujian.module.product.mapper.SpuMapper;
import com.sujian.module.product.mapper.SkuMapper;
import com.sujian.module.product.service.ProductService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 商品服务实现类
 *
 * <p><b>P1 阶段重点学习内容：</b></p>
 * <ol>
 *   <li>MyBatis-Plus 分页查询（Page<T>）</li>
 *   <li>批量插入（saveBatch）</li>
 *   <li>LambdaQueryWrapper 类型安全查询</li>
 *   <li>事务控制（@Transactional）</li>
 * </ol>
 *
 * <p><b>P7 阶段重点：缓存防护（防穿透 / 防击穿 / 两级缓存）</b></p>
 * <pre>
 * 读取链路（详情接口）：
 *   布隆过滤器（防穿透）→ Caffeine 本地缓存 → Redis 缓存 → 互斥锁（防击穿）→ DB
 *
 * 三级缓存 + 两道防线，逐层挡掉无效请求：
 *   - 布隆过滤器：挡住"查询不存在的商品"（缓存穿透）
 *   - Caffeine：JVM 内存，最快（~0.01ms）
 *   - Redis：分布式共享缓存（~1ms）
 *   - SETNX 互斥锁：缓存过期瞬间只放一个线程进 DB（缓存击穿）
 * </pre>
 */
@Slf4j
@Service                          // 标记为 Service 层组件
@RequiredArgsConstructor         // Lombok：自动生成含 final 字段的构造函数
public class ProductServiceImpl implements ProductService {

    private final SpuMapper spuMapper;    // SPU 数据访问层
    private final SkuMapper skuMapper;    // SKU 数据访问层
    private final EsSyncProducer esSyncProducer;  // P6：ES 同步消息生产者

    // ==================== P7 缓存防护依赖 ====================
    private final StringRedisTemplate stringRedisTemplate;  // Redis 操作（key/value 都是 String）
    private final ObjectMapper objectMapper;                // JSON 序列化（Spring 管理的实例，读写对称）
    private final BloomFilterConfig bloomFilterConfig;      // 布隆过滤器（防缓存穿透）
    private final Cache<String, Object> caffeineCache;      // Caffeine 本地缓存（二级缓存第一层）

    /** 商品详情缓存 key 前缀（cache:spu:{id}，TTL 5 分钟，见开发文档 5.1） */
    private static final String SPU_CACHE_KEY = "cache:spu:";
    /** 商品详情互斥锁 key 前缀（cache:lock:spu:{id}，SETNX 锁，TTL 10 秒） */
    private static final String SPU_LOCK_KEY = "cache:lock:spu:";
    /** 首页商品列表缓存 key（cache:home:products） */
    private static final String HOME_CACHE_KEY = "cache:home:products";
    /** 缓存 TTL：5 分钟 */
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);
    /** 互斥锁 TTL：10 秒（防止持锁线程异常时锁永远不释放） */
    private static final Duration LOCK_TTL = Duration.ofSeconds(10);

    /**
     * 创建商品（SPU + SKU）
     *
     * <p><b>事务说明：</b></p>
     * 这里不需要 @Transactional，因为：
     *   1. SPU 和 SKU 是分开的表，没有外键约束
     *   2. 即使 SKU 插入失败，SPU 仍然存在（虽然会变成孤儿数据）
     *   3. P2 订单模块会有更严格的事务要求
     *
     * @param request 创建请求
     * @return 创建的 SPU ID
     * @throws BizException SKU 列表为空时抛出
     */
    @Override
    public Long createSpu(SpuCreateRequest request) {
        // 1. 校验 SKU 列表不为空
        if (request.getSkus() == null || request.getSkus().isEmpty()) {
            throw new BizException("至少需要一个 SKU");
        }

        // 2. 创建 SPU
        Spu spu = new Spu();
        spu.setName(request.getName());
        spu.setCategoryId(request.getCategoryId());
        spu.setDescription(request.getDescription());
        spu.setImage(request.getImage());
        spu.setStatus(1);  // 默认上架
        spuMapper.insert(spu);  // 插入后 spu.getId() 会被自动填充

        // 3. 批量创建 SKU
        List<Sku> skus = request.getSkus().stream()
                .map(skuReq -> {
                    Sku sku = new Sku();
                    sku.setSpuId(spu.getId());           // 关联 SPU
                    sku.setSpec(skuReq.getSpec());       // 规格描述
                    sku.setPrice(skuReq.getPrice());     // 原价
                    sku.setStock(skuReq.getStock());     // 初始库存
                    sku.setImage(skuReq.getImage() != null
                            ? skuReq.getImage()
                            : spu.getImage());          // 图片优先用 SKU 的，否则用 SPU 的
                    sku.setStatus(1);                    // 默认上架
                    return sku;
                })
                .toList();

        // 批量插入 SKU（比循环 insert 性能更好）
        skuMapper.insert(skus);

        // P6：发送 ES 同步消息（异步把商品灌入 ES 索引）
        // 💡 为什么放在最后？创建成功后 spu.getId() 才有值，且 MySQL 已落库，
        //    消费者拿到消息时能查到完整数据（先写库、后发消息，避免读到旧数据）
        esSyncProducer.sendUpsert(spu.getId());

        // P7：新商品 ID 加入布隆过滤器（否则下次查询会被布隆挡掉）
        bloomFilterConfig.add(spu.getId());
        // P7：首页列表缓存失效（新商品上架，列表数据变了）
        invalidateHomeCache();

        return spu.getId();
    }

    /**
     * 更新商品（上下架、改价、改规格等）
     *
     * <p><b>业务逻辑：</b></p>
     * <ol>
     *   <li>校验 SPU 存在</li>
     *   <li>更新 SPU 基本信息（名称、描述、图片、状态）</li>
     *   <li>如果请求中包含 skus 列表，则同步更新对应 SKU 的价格/库存/规格</li>
     *   <li>如果请求中 skus 为空，则不更新 SKU（只更新 SPU 信息）</li>
     * </ol>
     *
     * <p><b>⚠️ 为什么不用事务？</b></p>
     * SPU 和 SKU 是独立的表，没有外键约束。
     * 但即使 SKU 更新失败，SPU 信息已经写入，数据不一致风险较低。
     * P2 订单模块会有更严格的事务要求。
     *
     * @param id      SPU ID
     * @param request 更新内容
     * @throws BizException SPU 不存在时抛出
     */
    @Override
    public void updateSpu(Long id, SpuCreateRequest request) {
        // 1. 校验 SPU 是否存在
        Spu spu = spuMapper.selectById(id);
        if (spu == null) {
            throw new BizException("商品不存在");
        }

        // 2. 更新 SPU 基本信息
        // ⚠️ 只更新非 null 字段，避免把前端没传的字段覆盖为 null
        Spu updateSpu = new Spu();
        if (request.getName() != null) {
            updateSpu.setName(request.getName());
        }
        if (request.getCategoryId() != null) {
            updateSpu.setCategoryId(request.getCategoryId());
        }
        if (request.getDescription() != null) {
            updateSpu.setDescription(request.getDescription());
        }
        if (request.getImage() != null) {
            updateSpu.setImage(request.getImage());
        }
        // status 特殊处理：0=下架，1=上架（前端显式传状态时才更新）
        if (request.getStatus() != null) {
            updateSpu.setStatus(request.getStatus());
        }
        spuMapper.updateById(updateSpu);

        // 3. 如果有 SKU 更新列表，同步更新 SKU
        // ⚠️ 注意：这里只更新请求中携带了 id 的 SKU（即精确匹配）
        // 如果前端想新增 SKU，需要在 createSpu 时一次性传入；更新操作只改已有 SKU
        if (request.getSkus() != null && !request.getSkus().isEmpty()) {
            for (SpuCreateRequest.SkuCreateRequest skuReq : request.getSkus()) {
                // 只更新有 id 的 SKU（前端必须传入要修改的 SKU ID）
                if (skuReq.getId() == null) {
                    continue;
                }
                Sku updateSku = new Sku();
                updateSku.setId(skuReq.getId());
                if (skuReq.getPrice() != null) {
                    updateSku.setPrice(skuReq.getPrice());  // 改价
                }
                if (skuReq.getStock() != null) {
                    updateSku.setStock(skuReq.getStock());  // 改库存
                }
                if (skuReq.getSpec() != null) {
                    updateSku.setSpec(skuReq.getSpec());    // 改规格
                }
                if (skuReq.getImage() != null) {
                    updateSku.setImage(skuReq.getImage());
                }
                skuMapper.updateById(updateSku);
            }
        }

        // P6：商品信息变更 → 异步同步到 ES（消费者会以最新 MySQL 数据重建文档）
        esSyncProducer.sendUpsert(id);

        // P7：更新商品 → 删除 Redis/Caffeine 缓存（下次查询时重建）
        invalidateSpuCache(id);
    }

    /**
     * 逻辑删除商品
     *
     * <p><b>⚠️ 为什么用逻辑删除？</b></p>
     * 见 UserServiceImpl 中的注释说明。
     */
    @Override
    public void deleteSpu(Long id) {
        // MyBatis-Plus 逻辑删除：UPDATE spu SET status = 0 WHERE id = ?
        // 不是物理删除！保留了数据，方便追溯
        spuMapper.deleteById(id);

        // P6：商品删除 → 从 ES 索引移除文档（否则下架商品仍会被搜到）
        esSyncProducer.sendDelete(id);

        // P7：删除商品 → 清理缓存（注意：布隆过滤器不删，布隆不支持删除操作，
        //     删除后 mightContain 仍返回 true，靠"Redis 无缓存 → DB 查不到 → 返回 null"兜底）
        invalidateSpuCache(id);
    }

    /**
     * 分页查询 SPU 列表
     *
     * <p><b>分页原理：</b></p>
     * <pre>
     * Page<Spu> page = new Page<>(current, size);
     *   current：当前页码（从 1 开始）
     *   size：每页条数
     *
     * LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<>()
     *     .eq(Spu::getStatus, 1)          // 只查上架商品
     *     .like(StringUtils.isNotBlank(name), Spu::getName, name)  // 模糊搜索
     *     .eq(categoryId != null, Spu::getCategoryId, categoryId); // 类目筛选
     *
     * Page<Spu> result = spuMapper.selectPage(page, wrapper);
     *   result.getList()：当前页数据
     *   result.getTotal()：总记录数
     *   result.getCurrent()：当前页码
     *   result.getSize()：每页条数
     * </pre>
     *
     * <p><b>⚠️ 分页插件必须配置：</b></p>
     * 在 MyBatisPlusConfig 中配置了 PaginationInnerInterceptor，
     * 否则 selectPage() 会返回全量数据而不是分页数据。
     *
     * @param page       页码（从 1 开始）
     * @param size       每页条数
     * @param name       商品名称（可选，模糊搜索）
     * @param categoryId 类目 ID（可选）
     * @return 分页结果
     */
    @Override
    public SpuPageVO getSpuList(Long page, Long size, String name, Long categoryId) {
        // ==================== P7：首页热点列表走两级缓存 ====================
        // 💡 只缓存"首页默认列表"（第 1 页、每页 10 条、无任何筛选条件）：
        //    这个请求是用户打开首页时必然触发的最高频热点，
        //    而带筛选/翻页的请求参数组合无限多，不适合缓存。
        boolean isHomeDefault = page != null && page == 1
                && size != null && size == 10
                && (name == null || name.isEmpty())
                && categoryId == null;

        if (isHomeDefault) {
            // 1. Caffeine 本地缓存（最快，JVM 内存）
            SpuPageVO local = (SpuPageVO) caffeineCache.getIfPresent(HOME_CACHE_KEY);
            if (local != null) {
                return local;
            }
            // 2. Redis 分布式缓存
            String json = stringRedisTemplate.opsForValue().get(HOME_CACHE_KEY);
            if (json != null) {
                try {
                    SpuPageVO vo = objectMapper.readValue(json, SpuPageVO.class);
                    caffeineCache.put(HOME_CACHE_KEY, vo);  // 💡 回填本地缓存
                    return vo;
                } catch (JsonProcessingException e) {
                    // 缓存 JSON 损坏：删除脏数据，继续查 DB 重建
                    log.error("[商品缓存] 首页列表缓存反序列化失败，删除后重建: {}", e.getMessage());
                    stringRedisTemplate.delete(HOME_CACHE_KEY);
                }
            }
            // 3. 查 DB（唯一一次昂贵操作）
            SpuPageVO vo = querySpuListFromDb(page, size, name, categoryId);
            try {
                stringRedisTemplate.opsForValue().set(
                        HOME_CACHE_KEY, objectMapper.writeValueAsString(vo), CACHE_TTL);
            } catch (JsonProcessingException e) {
                log.error("[商品缓存] 首页列表缓存序列化失败: {}", e.getMessage());
            }
            caffeineCache.put(HOME_CACHE_KEY, vo);
            return vo;
        }

        // 非首页默认请求：直接查 DB（避免缓存被参数组合打爆）
        return querySpuListFromDb(page, size, name, categoryId);
    }

    /**
     * 从数据库查询 SPU 分页列表（getSpuList 的 DB 实现，缓存未命中时调用）
     */
    private SpuPageVO querySpuListFromDb(Long page, Long size, String name, Long categoryId) {
        // 1. 创建分页对象
        Page<Spu> pageObj = new Page<>(page, size);

        // 2. 构建查询条件
        LambdaQueryWrapper<Spu> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Spu::getStatus, 1);  // 只查上架商品
        if (name != null && !name.isEmpty()) {
            wrapper.like(Spu::getName, name);  // 模糊搜索
        }
        if (categoryId != null) {
            wrapper.eq(Spu::getCategoryId, categoryId);  // 类目筛选
        }

        // 3. 执行分页查询
        Page<Spu> result = spuMapper.selectPage(pageObj, wrapper);

        // 4. 转换为 VO（只返回摘要信息，不含 SKU 详情）
        List<SpuPageVO.SpuSummaryVO> list = result.getRecords().stream()
                .map(spu -> {
                    SpuPageVO.SpuSummaryVO vo = new SpuPageVO.SpuSummaryVO();
                    vo.setId(spu.getId());
                    vo.setName(spu.getName());
                    vo.setCategoryId(spu.getCategoryId());
                    vo.setImage(spu.getImage());
                    vo.setStatus(spu.getStatus());
                    vo.setCreatedAt(spu.getCreatedAt());

                    // 查询该 SPU 下所有 SKU，计算价格范围
                    List<Sku> skus = skuMapper.selectList(
                            new LambdaQueryWrapper<Sku>()
                                    .eq(Sku::getSpuId, spu.getId())
                                    .eq(Sku::getStatus, 1)
                    );
                    if (!skus.isEmpty()) {
                        BigDecimal minPrice = skus.stream()
                                .map(Sku::getPrice)
                                .min(BigDecimal::compareTo)
                                .orElse(BigDecimal.ZERO);
                        BigDecimal maxPrice = skus.stream()
                                .map(Sku::getPrice)
                                .max(BigDecimal::compareTo)
                                .orElse(BigDecimal.ZERO);
                        vo.setPriceRange(new BigDecimal[]{minPrice, maxPrice});

                        // 计算总库存（仅统计上架 SKU）
                        int totalStock = skus.stream()
                                .mapToInt(s -> s.getStock() == null ? 0 : s.getStock())
                                .sum();
                        vo.setTotalStock(totalStock);

                        // 将 SKU 信息一并返回，前端可直接用于库存展示和规格选择
                        vo.setSkus(skus.stream().map(s -> {
                            SpuPageVO.SpuSummaryVO.SkuSummary item = new SpuPageVO.SpuSummaryVO.SkuSummary();
                            item.setId(s.getId());
                            item.setSpec(s.getSpec());
                            item.setPrice(s.getPrice());
                            item.setStock(s.getStock());
                            item.setImage(s.getImage());
                            return item;
                        }).collect(Collectors.toList()));
                    }

                    return vo;
                })
                .collect(Collectors.toList());

        // 5. 构建响应
        SpuPageVO vo = new SpuPageVO();
        vo.setPage(result.getCurrent());
        vo.setSize(result.getSize());
        vo.setTotal(result.getTotal());
        vo.setList(list);

        return vo;
    }

    /**
     * 查询 SPU 详情（含 SKU 列表）
     *
     * <p><b>查询步骤：</b></p>
     * <ol>
     *   <li>根据 id 查询 SPU</li>
     *   <li>根据 spuId 查询所有 SKU</li>
     *   <li>组装 SpuDetailVO</li>
     * </ol>
     *
     * <p><b>⚠️ 如果 SPU 不存在怎么办？</b></p>
     * selectOne() 如果查到多条会抛异常，所以用 selectById() 更安全。
     * 如果找不到，返回 null，调用方需要判断。
     *
     * @param id SPU ID
     * @return SPU 详情（含 SKU 列表），找不到时返回 null
     */
    @Override
    public SpuDetailVO getSpuDetail(Long id) {
        // ==================== P7 第一层：布隆过滤器（防缓存穿透） ====================
        // 💡 缓存穿透：请求一个"根本不存在"的商品 ID，缓存永远不命中 → 每次都打 DB。
        //    布隆过滤器用 ~1MB 内存记住"所有真实存在的 ID"，
        //    不存在的一秒内被拦截（可能误判存在，但不会误判不存在）。
        if (!bloomFilterConfig.mightContain(id)) {
            log.info("[商品缓存] 布隆过滤器判定商品不存在，直接返回 id={}", id);
            return null;
        }

        // ==================== P7 第二层：Caffeine 本地缓存 ====================
        String cacheKey = SPU_CACHE_KEY + id;
        SpuDetailVO local = (SpuDetailVO) caffeineCache.getIfPresent(cacheKey);
        if (local != null) {
            return local;
        }

        // ==================== P7 第三层：Redis 分布式缓存 ====================
        String json = stringRedisTemplate.opsForValue().get(cacheKey);
        if (json != null) {
            try {
                SpuDetailVO vo = objectMapper.readValue(json, SpuDetailVO.class);
                caffeineCache.put(cacheKey, vo);  // 💡 回填本地缓存（下次更快）
                return vo;
            } catch (JsonProcessingException e) {
                // 缓存数据损坏：删掉，走 DB 重建
                log.error("[商品缓存] 商品详情缓存反序列化失败，删除后重建 id={}, err={}", id, e.getMessage());
                stringRedisTemplate.delete(cacheKey);
            }
        }

        // ==================== P7 第四层：SETNX 互斥锁（防缓存击穿） ====================
        // 💡 缓存击穿：缓存刚过期的一瞬间，大量并发请求同时到达 → 全部打 DB。
        //    SETNX 保证"只有一个线程"进 DB 重建缓存，其余线程等待/重试。
        // ⚠️ 锁必须带 TTL（10s）：防止持锁线程异常崩溃，锁永远不释放（死锁）
        String lockKey = SPU_LOCK_KEY + id;
        Boolean locked = stringRedisTemplate.opsForValue()
                .setIfAbsent(lockKey, "1", LOCK_TTL);
        if (Boolean.TRUE.equals(locked)) {
            try {
                // 💡 锁内双重检查：抢到锁的线程，可能上一个持锁线程刚写完缓存
                String json2 = stringRedisTemplate.opsForValue().get(cacheKey);
                if (json2 != null) {
                    SpuDetailVO vo = objectMapper.readValue(json2, SpuDetailVO.class);
                    caffeineCache.put(cacheKey, vo);
                    return vo;
                }
                // 查 DB 并组装（只有这一个线程执行，其余线程都在等待锁）
                SpuDetailVO vo = queryDetailFromDb(id);
                if (vo != null) {
                    // 写 Redis 缓存（TTL 5 分钟）+ 回填 Caffeine
                    stringRedisTemplate.opsForValue().set(
                            cacheKey, objectMapper.writeValueAsString(vo), CACHE_TTL);
                    caffeineCache.put(cacheKey, vo);
                }
                return vo;
            } catch (JsonProcessingException e) {
                log.error("[商品缓存] 商品详情缓存序列化失败 id={}, err={}", id, e.getMessage());
                return queryDetailFromDb(id);  // 兜底：直接查 DB
            } finally {
                // ⚠️ finally 保证锁一定释放（即使上面抛异常）
                stringRedisTemplate.delete(lockKey);
            }
        } else {
            // 没抢到锁：说明其他线程正在重建缓存，自旋等待 + 重试读缓存（最多 3 次）
            for (int i = 0; i < 3; i++) {
                try {
                    Thread.sleep(50);  // 让出 CPU，等持锁线程写完缓存
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                String json3 = stringRedisTemplate.opsForValue().get(cacheKey);
                if (json3 != null) {
                    try {
                        SpuDetailVO vo = objectMapper.readValue(json3, SpuDetailVO.class);
                        caffeineCache.put(cacheKey, vo);
                        return vo;
                    } catch (JsonProcessingException ignored) {
                        // 缓存还在写（半截 JSON），继续等
                    }
                }
            }
            // 重试仍失败：直接查 DB 兜底（保证可用性优先于一致性）
            log.warn("[商品缓存] 互斥锁等待超时，直接查 DB 兜底 id={}", id);
            return queryDetailFromDb(id);
        }
    }

    /**
     * 从数据库查询 SPU 详情（getSpuDetail 的 DB 实现，缓存未命中时调用）
     */
    private SpuDetailVO queryDetailFromDb(Long id) {
        // 1. 查询 SPU
        Spu spu = spuMapper.selectById(id);
        if (spu == null) {
            return null;  // 或者抛出 BizException("商品不存在")
        }

        // 2. 查询所有 SKU
        List<Sku> skus = skuMapper.selectList(
                new LambdaQueryWrapper<Sku>()
                        .eq(Sku::getSpuId, id)
                        .eq(Sku::getStatus, 1)  // 只查上架的 SKU
        );

        // 3. 组装 VO
        SpuDetailVO vo = new SpuDetailVO();
        vo.setId(spu.getId());
        vo.setName(spu.getName());
        vo.setCategoryId(spu.getCategoryId());
        vo.setDescription(spu.getDescription());
        vo.setImage(spu.getImage());
        vo.setStatus(spu.getStatus());

        // 转换 SKU 列表
        List<SpuDetailVO.SkuVO> skuVOs = skus.stream()
                .map(sku -> {
                    SpuDetailVO.SkuVO skuVO = new SpuDetailVO.SkuVO();
                    skuVO.setId(sku.getId());
                    skuVO.setSpuId(sku.getSpuId());
                    skuVO.setSpec(sku.getSpec());
                    skuVO.setPrice(sku.getPrice());
                    skuVO.setStock(sku.getStock());
                    skuVO.setImage(sku.getImage());
                    skuVO.setStatus(sku.getStatus());
                    return skuVO;
                })
                .collect(Collectors.toList());

        vo.setSkus(skuVOs);

        return vo;
    }

    // ==================== P7 缓存失效 ====================

    /**
     * 商品变更后失效缓存：Redis + Caffeine 双删
     *
     * <p><b>💡 为什么 Redis 和 Caffeine 都要删？</b></p>
     * 只删 Redis 的话，本机 Caffeine 里还是旧数据（本地缓存不会自动感知 Redis 变化）。
     * 写操作必须"双删"才能保证下一次读取拿到最新数据。
     */
    private void invalidateSpuCache(Long spuId) {
        String cacheKey = SPU_CACHE_KEY + spuId;
        stringRedisTemplate.delete(cacheKey);   // 删 Redis
        caffeineCache.invalidate(cacheKey);     // 删本地
        invalidateHomeCache();                  // 列表也变了
        log.info("[商品缓存] 已失效缓存 spuId={}", spuId);
    }

    /**
     * 首页列表缓存失效（商品创建/更新/删除都会影响列表数据）
     */
    private void invalidateHomeCache() {
        stringRedisTemplate.delete(HOME_CACHE_KEY);
        caffeineCache.invalidate(HOME_CACHE_KEY);
    }
}
