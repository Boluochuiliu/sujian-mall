package com.sujian.module.product.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * SPU 分页查询响应 VO
 *
 * <p><b>分页参数：</b></p>
 * <ul>
 *   <li>page：当前页码（从 1 开始）</li>
 *   <li>size：每页条数</li>
 *   <li>total：总记录数（用于前端计算总页数）</li>
 *   <li>list：当前页数据列表</li>
 * </ul>
 *
 * <p><b>为什么 price 是 BigDecimal 数组而不是单个字段？</b></p>
 * SPU 下可能有多个 SKU，每个 SKU 价格可能不同。
 * 这里返回价格范围（minPrice ~ maxPrice），方便前端展示。
 */
@Data
public class SpuPageVO {

    /** 当前页码 */
    private Long page;

    /** 每页条数 */
    private Long size;

    /** 总记录数 */
    private Long total;

    /** 当前页数据列表 */
    private List<SpuSummaryVO> list;

    /**
     * SPU 摘要信息（列表页用）
     * 含 SKU 列表和总库存，供前端计算缺货状态和展示规格选项
     */
    @Data
    public static class SpuSummaryVO {
        private Long id;
        private String name;
        private Long categoryId;
        private String image;
        /** 价格范围（[最低价格, 最高价格]） */
        private BigDecimal[] priceRange;
        /** 总库存（所有上架 SKU 的 stock 之和） */
        private Integer totalStock;
        private Integer status;
        private LocalDateTime createdAt;
        /** SKU 列表（供前端显示规格选项和库存） */
        private List<SkuSummary> skus;

        @Data
        public static class SkuSummary {
            private Long id;
            private String spec;
            private BigDecimal price;
            private Integer stock;
            private String image;
        }
    }
}
