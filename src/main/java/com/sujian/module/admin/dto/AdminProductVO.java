package com.sujian.module.admin.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 商品分页查询响应 VO（管理后台用，含统计字段）
 */
@Data
public class AdminProductVO {
    private Long id;
    private String name;
    private Long categoryId;
    private String image;
    private Integer status;
    private String description;
    /** 总库存（所有 SKU stock 之和） */
    private Integer totalStock;
    /** 总销量（所有 SKU stock 初始值之和 - 当前值之和，简化计算） */
    private Integer totalSold;
    private java.time.LocalDateTime createdAt;
}
