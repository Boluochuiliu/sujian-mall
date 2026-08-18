package com.sujian.module.product.es;

import com.sujian.module.product.dto.SpuPageVO;

/**
 * 商品 ES 搜索服务
 *
 * <p><b>P6 核心：把"搜得到、搜得准、搜得快"落地。</b></p>
 * <pre>
 * 本接口分两部分职责：
 *   1. 数据同步（写）：upsertDoc / deleteDoc / rebuildAll —— 保证 ES 与 MySQL 一致
 *   2. 搜索（读）：search —— 全文检索 + 过滤 + 排序 + 分页 + 高亮
 *
 * 读写分离是 ES 的核心用法：
 *   MySQL 是"真相源"（CUD 都走 MySQL 事务），ES 是"检索副本"。
 * </pre>
 */
public interface EsSearchService {

    /** 索引名（与 @Document 保持一致，删除/初始化时使用） */
    String INDEX_NAME = "sujian_product";

    /**
     * 启动时确保索引存在（不存在则按 EsProductDoc 注解创建）
     */
    void ensureIndex();

    /**
     * 新增/更新单个商品文档（MQ 消费者调用）
     *
     * @param spuId SPU ID
     */
    void upsertDoc(Long spuId);

    /**
     * 删除单个商品文档（MQ 消费者调用）
     *
     * @param spuId SPU ID
     */
    void deleteDoc(Long spuId);

    /**
     * 全量重建索引（管理后台接口调用）
     *
     * <p><b>💡 什么时候用？</b></p>
     * 初始化部署、索引数据错乱、MySQL 数据被手工改过时，
     * 一键把 MySQL 所有上架商品重新灌入 ES。
     */
    int rebuildAll();

    /**
     * 搜索商品
     *
     * @param keyword    关键词（可空：空则查全部）
     * @param categoryId 类目过滤（可空）
     * @param minPrice   最低价过滤（可空）
     * @param maxPrice   最高价过滤（可空）
     * @param sort       排序：null/score(相关度) price_asc price_desc sales_desc
     * @param page       页码（从 1 开始）
     * @param size       每页条数
     * @return 分页结果
     */
    SpuPageVO search(String keyword, Long categoryId,
                     java.math.BigDecimal minPrice, java.math.BigDecimal maxPrice,
                     String sort, Long page, Long size);
}
