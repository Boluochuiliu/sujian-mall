package com.sujian.module.product.es;

import co.elastic.clients.elasticsearch._types.SortOptions;
import co.elastic.clients.elasticsearch._types.SortOrder;
import co.elastic.clients.elasticsearch._types.query_dsl.BoolQuery;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sujian.module.product.dto.SpuPageVO;
import com.sujian.module.product.dto.SpuSalesVO;
import com.sujian.module.product.entity.Sku;
import com.sujian.module.product.entity.Spu;
import com.sujian.module.product.mapper.SkuMapper;
import com.sujian.module.product.mapper.SpuMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.elasticsearch.client.elc.NativeQueryBuilder;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.mapping.IndexCoordinates;
import org.springframework.data.elasticsearch.core.query.HighlightQuery;
import org.springframework.data.elasticsearch.core.query.highlight.Highlight;
import org.springframework.data.elasticsearch.core.query.highlight.HighlightField;
import org.springframework.data.elasticsearch.core.query.highlight.HighlightFieldParameters;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 商品 ES 搜索服务实现
 *
 * <p><b>P6 核心知识点：</b></p>
 * <pre>
 * 1. 索引初始化：启动时按 @Document 注解创建索引（相当于 MySQL 建表）
 * 2. 数据同步：MySQL 是真相源，ES 是检索副本（MQ 异步同步）
 * 3. 搜索：IK 分词 + 多字段加权匹配 + 过滤 + 排序 + 分页 + 高亮
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EsSearchServiceImpl implements EsSearchService {

    private final ElasticsearchOperations operations;
    private final SpuMapper spuMapper;
    private final SkuMapper skuMapper;

    // ==================== 索引初始化 ====================

    /**
     * 启动时确保索引存在。
     *
     * <p><b>💡 为什么不用"自动创建索引"？</b></p>
     * Spring Data ES 可以在第一次 save 时自动创建索引，但自动创建的
     * mapping 不带我们的 ik_max_word 分词器配置。这里手动 createWithMapping()
     * 按 EsProductDoc 的 @Field 注解生成完整的 mapping（含分词器）。
     */
    @Override
    public void ensureIndex() {
        IndexOperations indexOps = operations.indexOps(EsProductDoc.class);
        if (!indexOps.exists()) {
            boolean created = indexOps.createWithMapping();
            log.info("[ES] 索引不存在，已创建: {} = {}", INDEX_NAME, created);
        } else {
            log.info("[ES] 索引已存在: {}", INDEX_NAME);
        }
    }

    // ==================== 数据同步（写） ====================

    /**
     * 新增/更新单个商品文档
     *
     * <p><b>⚠️ 为什么是 UPSERT 而不是先查再决定 insert/update？</b></p>
     * ES 的 _id 就是 spu.id，写入相同 _id 的文档会自动覆盖旧文档
     * （upsert 语义）。所以新增和更新走同一个方法，天然幂等。
     */
    @Override
    public void upsertDoc(Long spuId) {
        Spu spu = spuMapper.selectById(spuId);
        if (spu == null) {
            log.warn("[ES] SPU 不存在，跳过同步 spuId={}", spuId);
            return;
        }
        // 已删除（逻辑删除 status=0）的商品也从索引中移除
        if (spu.getStatus() == null || spu.getStatus() != 1) {
            deleteDoc(spuId);
            return;
        }

        EsProductDoc doc = buildDoc(spu);
        operations.save(doc);
        log.info("[ES] 已同步商品文档 spuId={}, name={}", spuId, spu.getName());
    }

    /**
     * 删除单个商品文档
     */
    @Override
    public void deleteDoc(Long spuId) {
        operations.delete(String.valueOf(spuId), IndexCoordinates.of(INDEX_NAME));
        log.info("[ES] 已删除商品文档 spuId={}", spuId);
    }

    /**
     * 全量重建索引（管理后台触发）
     *
     * <p><b>💡 为什么要有全量重建？</b></p>
     * 增量同步（MQ）可能因为消息丢失、ES 宕机等原因造成数据不一致。
     * 全量重建是"对账兜底"手段：以 MySQL 为准，把上架商品全部重灌一遍。
     */
    @Override
    public int rebuildAll() {
        // 1. 先删除旧索引，再重建（避免残留脏数据）
        IndexOperations indexOps = operations.indexOps(EsProductDoc.class);
        if (indexOps.exists()) {
            indexOps.delete();
        }
        indexOps.createWithMapping();

        // 2. 查询所有上架 SPU
        List<Spu> spus = spuMapper.selectList(
                new LambdaQueryWrapper<Spu>().eq(Spu::getStatus, 1));
        if (spus.isEmpty()) {
            log.info("[ES] 全量重建：无上架商品");
            return 0;
        }

        // 3. 一次性查出所有 SPU 的销量（避免 N+1 查询）
        Map<Long, Integer> salesMap = spuMapper.selectAllSalesCount().stream()
                .collect(Collectors.toMap(SpuSalesVO::getSpuId, SpuSalesVO::getSalesCount));

        // 4. 批量构建文档（List 批量写入比循环单条快一个数量级）
        List<EsProductDoc> docs = new ArrayList<>(spus.size());
        for (Spu spu : spus) {
            EsProductDoc doc = buildDoc(spu);
            Integer sales = salesMap.get(spu.getId());
            doc.setSalesCount(sales == null ? 0 : sales);
            docs.add(doc);
        }

        operations.save(docs);
        log.info("[ES] 全量重建完成，共 {} 条", docs.size());
        return docs.size();
    }

    // ==================== 搜索（读） ====================

    /**
     * 商品搜索
     *
     * <p><b>搜索 DSL 拆解（BoolQuery）：</b></p>
     * <pre>
     * must   ：关键词匹配（IK 分词后的倒排索引命中）→ 贡献相关度分数
     * filter ：过滤条件（类目/价格/上架状态）→ 不贡献分数但缩小范围
     *
     * 为什么"上架状态"放 filter 而不是 must？
     *   filter 会被 ES 缓存，且不参与打分 —— 高频过滤条件放 filter 性能更好。
     * </pre>
     */
    @Override
    public SpuPageVO search(String keyword, Long categoryId,
                            BigDecimal minPrice, BigDecimal maxPrice,
                            String sort, Long page, Long size) {
        int pageNum = (page == null || page < 1) ? 1 : page.intValue();
        int pageSize = (size == null || size < 1) ? 10 : size.intValue();

        // 1. 构建 BoolQuery：must(关键词) + filter(过滤条件)
        BoolQuery.Builder bool = new BoolQuery.Builder();

        // 关键词：多字段加权匹配（name 权重最高，规格次之，描述最低）
        if (keyword != null && !keyword.isBlank()) {
            bool.must(m -> m.multiMatch(mm -> mm
                    .query(keyword.trim())
                    .fields(List.of("name^3", "skuSpecs^2", "description^1"))));
        }

        // 过滤：只搜上架商品
        bool.filter(f -> f.term(t -> t.field("status").value(1)));
        // 过滤：类目
        if (categoryId != null) {
            bool.filter(f -> f.term(t -> t.field("categoryId").value(categoryId)));
        }
        // 过滤：价格区间（商品 [minPrice,maxPrice] 与查询区间有交集）
        if (minPrice != null) {
            bool.filter(f -> f.range(r -> r.number(n ->
                    n.field("maxPrice").gte(minPrice.doubleValue()))));
        }
        if (maxPrice != null) {
            bool.filter(f -> f.range(r -> r.number(n ->
                    n.field("minPrice").lte(maxPrice.doubleValue()))));
        }

        // 2. 构建查询（分页 + 排序 + 高亮）
        NativeQueryBuilder queryBuilder = NativeQuery.builder()
                .withQuery(bool.build()._toQuery())
                .withPageable(PageRequest.of(pageNum - 1, pageSize));

        // 排序：默认相关度，可选 价格/销量/最新
        applySort(queryBuilder, sort);

        // 高亮：命中关键词的 name 片段用 <em> 包裹，前端可标红展示
        applyHighlight(queryBuilder);

        // 3. 执行搜索
        SearchHits<EsProductDoc> hits = operations.search(queryBuilder.build(), EsProductDoc.class);

        // 4. 结果转换（ES 文档 → 前端 VO）
        List<SpuPageVO.SpuSummaryVO> list = hits.getSearchHits().stream()
                .map(this::toVO)
                .collect(Collectors.toList());

        SpuPageVO vo = new SpuPageVO();
        vo.setPage((long) pageNum);
        vo.setSize((long) pageSize);
        vo.setTotal(hits.getTotalHits());
        vo.setList(list);
        return vo;
    }

    // ==================== 私有方法 ====================

    /**
     * 排序策略
     *
     * <p><b>💡 排序为什么在 ES 做而不是 MySQL？</b></p>
     * 排序要作用在"搜索结果"上（先按关键词召回，再排序），
     * 如果在 MySQL 排序，就得把 ES 的召回结果回表查一遍再排 —— 多一次网络往返。
     * ES 的 field 排序是对倒排索引的 doc values 直接排序，毫秒级。
     */
    private void applySort(NativeQueryBuilder queryBuilder, String sort) {
        if (sort == null) {
            return; // 默认：相关度（_score）排序
        }
        SortOptions sortOption = switch (sort) {
            case "price_asc" -> SortOptions.of(s -> s.field(f ->
                    f.field("minPrice").order(SortOrder.Asc)));
            case "price_desc" -> SortOptions.of(s -> s.field(f ->
                    f.field("minPrice").order(SortOrder.Desc)));
            case "sales_desc" -> SortOptions.of(s -> s.field(f ->
                    f.field("salesCount").order(SortOrder.Desc)));
            case "newest" -> SortOptions.of(s -> s.field(f ->
                    f.field("createdAt").order(SortOrder.Desc)));
            default -> null; // 其他值：默认相关度
        };
        if (sortOption != null) {
            queryBuilder.withSort(sortOption);
        }
    }

    /**
     * 高亮配置：命中关键词的 name 片段用 &lt;em&gt; 包裹
     */
    private void applyHighlight(NativeQueryBuilder queryBuilder) {
        HighlightFieldParameters params = HighlightFieldParameters.builder()
                .withPreTags("<em>")
                .withPostTags("</em>")
                .build();
        HighlightField nameField = new HighlightField("name", params);
        Highlight highlight = new Highlight(List.of(nameField));
        queryBuilder.withHighlightQuery(new HighlightQuery(highlight, EsProductDoc.class));
    }

    /**
     * ES 文档 → 前端 VO
     *
     * <p><b>💡 为什么搜索接口返回的价格用 BigDecimal？</b></p>
     * ES 里存的是 Double（见 EsProductDoc 注释），但给前端时
     * 转回 BigDecimal 并格式化，保证金额展示精度。
     */
    private SpuPageVO.SpuSummaryVO toVO(SearchHit<EsProductDoc> hit) {
        EsProductDoc doc = hit.getContent();
        SpuPageVO.SpuSummaryVO vo = new SpuPageVO.SpuSummaryVO();
        vo.setId(doc.getId());
        vo.setName(doc.getName());
        vo.setCategoryId(doc.getCategoryId());
        vo.setImage(doc.getImage());
        vo.setTotalStock(doc.getTotalStock());
        vo.setStatus(doc.getStatus());
        // ES 存的是 ISO 字符串（见 EsProductDoc.createdAt 注释），读回转 LocalDateTime
        if (doc.getCreatedAt() != null) {
            vo.setCreatedAt(LocalDateTime.parse(doc.getCreatedAt(), DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        }

        // 价格范围（Double → BigDecimal）
        if (doc.getMinPrice() != null && doc.getMaxPrice() != null) {
            vo.setPriceRange(new BigDecimal[]{
                    doc.getMinPrice().setScale(2, RoundingMode.HALF_UP),
                    doc.getMaxPrice().setScale(2, RoundingMode.HALF_UP)
            });
        }

        // 高亮片段（如果有）：把带 <em> 的高亮文本放入 name，
        // 前端可用 v-html 渲染红色关键词（本方法返回原始 name 以防前端未处理标签）
        List<String> highlights = hit.getHighlightField("name");
        if (highlights != null && !highlights.isEmpty()) {
            vo.setName(highlights.get(0));
        }
        return vo;
    }

    /**
     * 组装 ES 文档：SPU 基础信息 + SKU 聚合信息（价格区间/总库存/规格）
     */
    private EsProductDoc buildDoc(Spu spu) {
        // 查询该 SPU 下所有上架 SKU
        List<Sku> skus = skuMapper.selectList(
                new LambdaQueryWrapper<Sku>()
                        .eq(Sku::getSpuId, spu.getId())
                        .eq(Sku::getStatus, 1));

        EsProductDoc doc = new EsProductDoc();
        doc.setId(spu.getId());
        doc.setName(spu.getName());
        doc.setCategoryId(spu.getCategoryId());
        doc.setDescription(spu.getDescription());
        doc.setImage(spu.getImage());
        doc.setStatus(spu.getStatus());
        // LocalDateTime → ISO 字符串（"2026-08-14T17:30:27"），保证排序正确 + 无转换坑
        doc.setCreatedAt(spu.getCreatedAt() == null ? null : spu.getCreatedAt().toString());

        if (skus.isEmpty()) {
            doc.setTotalStock(0);
            doc.setSkuSpecs("");
            doc.setMinPrice(BigDecimal.ZERO);
            doc.setMaxPrice(BigDecimal.ZERO);
        } else {
            // 价格区间：所有上架 SKU 的最低价/最高价
            BigDecimal min = skus.stream().map(Sku::getPrice).min(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
            BigDecimal max = skus.stream().map(Sku::getPrice).max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
            doc.setMinPrice(min);
            doc.setMaxPrice(max);
            // 总库存：上架 SKU 的 stock 之和
            doc.setTotalStock(skus.stream().mapToInt(s -> s.getStock() == null ? 0 : s.getStock()).sum());
            // 规格拼接：如 "256GB/黑色 512GB/白色"（IK 分词后可搜 "黑色 256"）
            doc.setSkuSpecs(skus.stream()
                    .map(Sku::getSpec)
                    .filter(spec -> spec != null && !spec.isBlank())
                    .collect(Collectors.joining(" ")));
        }

        // 销量（单条同步时单独统计；全量重建时由调用方覆盖）
        SpuSalesVO sales = spuMapper.selectSalesCountBySpuId(spu.getId());
        doc.setSalesCount(sales == null ? 0 : sales.getSalesCount());
        return doc;
    }
}
