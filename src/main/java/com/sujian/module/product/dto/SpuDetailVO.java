package com.sujian.module.product.dto;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * SPU 详情响应 VO
 *
 * <p><b>返回结构：</b></p>
 * <pre>
 * {
 *   "id": 1,
 *   "name": "iPhone 15",
 *   "categoryId": 100,
 *   "description": "...",
 *   "image": "https://...",
 *   "status": 1,
 *   "skus": [
 *     {
 *       "id": 1,
 *       "spuId": 1,
 *       "spec": "256GB/黑色",
 *       "price": 5999.00,
 *       "stock": 100,
 *       "image": "https://...",
 *       "status": 1
 *     }
 *   ]
 * }
 * </pre>
 *
 * <p><b>注意：</b></p>
 * price 字段存的是原价（sku.price），不是会员价。
 * 会员折扣价在下单时实时计算，不存数据库。
 */
@Data
public class SpuDetailVO {

    /** SPU ID */
    private Long id;

    /** 商品名称 */
    private String name;

    /** 类目 ID */
    private Long categoryId;

    /** 商品描述 */
    private String description;

    /** 商品主图 */
    private String image;

    /**
     * 商品状态
     * <ul>
     *   <li>0 = 下架</li>
     *   <li>1 = 上架</li>
     * </ul>
     */
    private Integer status;

    /** SKU 列表 */
    private List<SkuVO> skus;

    /**
     * SKU 视图对象
     */
    @Data
    public static class SkuVO {
        private Long id;
        private Long spuId;
        private String spec;
        /** 原价（非会员价） */
        private BigDecimal price;
        private Integer stock;
        private String image;
        private Integer status;
    }
}
