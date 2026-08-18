package com.sujian.module.admin.dto;

import lombok.Data;

import java.util.List;

/**
 * 管理后台商品列表 VO（含 SKU 信息，供前端计算总库存和规格展示）
 */
@Data
public class AdminSpuListVO {
    private Long id;
    private String name;
    private Long categoryId;
    private String image;
    private Integer status;
    private String description;
    /** 价格范围 [min, max] */
    private Object[] priceRange;
    private Integer totalStock;
    private Integer totalSold;
    private java.time.LocalDateTime createdAt;
    private List<AdminSkuItemVO> skus;

    @Data
    public static class AdminSkuItemVO {
        private Long id;
        private String spec;
        private java.math.BigDecimal price;
        private Integer stock;
        private String image;
    }
}
