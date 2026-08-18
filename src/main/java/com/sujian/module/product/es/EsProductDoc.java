package com.sujian.module.product.es;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;

import java.math.BigDecimal;

/**
 * 商品 Elasticsearch 文档模型
 *
 * <p><b>P6 阶段：为什么要把商品数据"复制"一份到 ES？</b></p>
 * <pre>
 * MySQL 的 LIKE '%关键词%' 模糊查询有两个致命问题：
 *   1. 性能差：无法走索引，全表扫描，数据量 10 万+ 时查询会变慢到秒级
 *   2. 不支持分词："高并发商城" 搜 "商城" 时 LIKE '%商城%' 能匹配，
 *      但搜 "并发" 时 LIKE '%高并发商城%' 匹配不上 —— 它只能整串匹配
 *
 * ES 是倒排索引搜索引擎：
 *   "高并发商城" 会被 IK 分词成 [高, 并发, 商城]
 *   搜 "并发" 时，倒排索引直接命中 → 毫秒级返回
 *
 * 所以：商品数据"双写"到 ES —— MySQL 负责事务和精确查询，
 * ES 负责全文检索（搜索是这个场景的核心诉求）。
 * </pre>
 *
 * <p><b>为什么字段要加 @Field 注解？</b></p>
 * <pre>
 * ES 每个字段都要指定类型（相当于建表语句），默认 Mapping 会把
 * 字符串都当 Text（全文检索）+ Keyword（精确匹配）双类型。
 * 但我们明确标注每个字段的类型和分词器，才能控制搜索行为：
 *
 *   Text    → 分词后检索（name/description/skuSpecs 用 IK 分词器）
 *   Keyword → 精确匹配（image 是 URL，不该被分词）
 *   Double  → 数值范围过滤（价格区间）
 *   Long    → 精确过滤（categoryId）
 * </pre>
 */
@Data
@Document(indexName = "sujian_product")   // 索引名 = ES 中的"数据库表"
public class EsProductDoc {

    /** 文档主键 = spu.id（保证 ES 与 MySQL 一一对应，方便同步/删除） */
    @Id
    private Long id;

    /**
     * 商品名称 —— 最核心的搜索字段
     *
     * <p><b>analyzer 与 searchAnalyzer 的区别：</b></p>
     * <pre>
     *   analyzer        ：写入时用的分词器（ik_max_word 最细粒度切分，索引更全）
     *   searchAnalyzer  ：查询时用的分词器（ik_smart 粗粒度，查询更准）
     *   两者配合：索引细、查询粗，兼顾召回率和准确率
     * </pre>
     */
    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String name;

    /** 类目 ID（精确过滤用） */
    @Field(type = FieldType.Long)
    private Long categoryId;

    /** 商品描述（IK 分词，可全文检索） */
    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String description;

    /** 商品主图 URL（Keyword：URL 不该被分词） */
    @Field(type = FieldType.Keyword)
    private String image;

    /**
     * 所有 SKU 规格拼接（如 "256GB/黑色 512GB/白色"）
     *
     * <p><b>💡 为什么要冗余这个字段？</b></p>
     * 用户搜索 "黑色 256GB" 时，命中的是 SKU 规格而不是 SPU 名称。
     * ES 是"宽表"模型（一个文档含全部信息），不像 MySQL 需要 JOIN。
     * 这就是 ES 与关系型数据库最本质的区别：空间换查询性能。
     */
    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String skuSpecs;

    /**
     * 最低价 / 最高价（价格区间过滤）
     *
     * <p><b>⚠️ 为什么 ES 里用 Double 而不是 BigDecimal？</b></p>
     * MySQL 金额用 BigDecimal 是为了"计算精度"（加减乘除不丢精度）。
     * ES 里价格只用于"范围过滤 + 排序"，不做计算，
     * 且索引字段本身需要支持排序，Double 足够。
     * 展示时前端拿到 Double 再格式化即可。
     */
    @Field(type = FieldType.Double)
    private BigDecimal minPrice;

    @Field(type = FieldType.Double)
    private BigDecimal maxPrice;

    /** 总库存（所有上架 SKU 库存之和，列表页展示"缺货"状态用） */
    @Field(type = FieldType.Integer)
    private Integer totalStock;

    /**
     * 销量（已支付订单的购买数量之和）
     *
     * <p><b>💡 为什么销量要冗余到 ES？</b></p>
     * 搜索排序常用"按销量"，如果不冗余，每次排序都要去 MySQL 聚合
     * order_item 表 —— 这在 ES 里是一条排序规则，在 MySQL 里是一次重查询。
     */
    @Field(type = FieldType.Integer)
    private Integer salesCount;

    /** 商品状态（0=下架 1=上架；搜索时只查 status=1 的） */
    @Field(type = FieldType.Integer)
    private Integer status;

    /**
     * 创建时间（ISO 字符串，如 "2026-08-14T17:30:27"）
     *
     * <p><b>⚠️ 为什么不用 ES 的 Date 类型？</b></p>
     * <pre>
     * 实测发现：Spring Data ES 5.5 写入 LocalDateTime 到 Date 字段时，
     * 时间部分会丢失（"2026-08-14 17:30:27" → "2026-08-14"），
     * 读回 LocalDateTime 时报转换异常。
     *
     * 改用 String 存储有两个好处：
     *   1. 读写零转换坑：写入原样存字符串，读回用 LocalDateTime.parse 还原
     *   2. 排序不受影响：ISO 格式 "yyyy-MM-ddTHH:mm:ss" 的字典序 == 时间序，
     *      所以 newest 排序（按 createdAt 字符串排序）依然正确
     * </pre>
     */
    @Field(type = FieldType.Keyword)
    private String createdAt;
}
