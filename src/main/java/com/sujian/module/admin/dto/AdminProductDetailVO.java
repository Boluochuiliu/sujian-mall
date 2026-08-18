package com.sujian.module.admin.dto;

import lombok.Data;

import java.util.List;

/**
 * 管理后台商品详情 VO（含完整 SKU 列表）
 */
@Data
public class AdminProductDetailVO {
    private Long id;
    private String name;
    private Long categoryId;
    private String image;
    private Integer status;
    private String description;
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
