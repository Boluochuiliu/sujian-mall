package com.sujian.module.product.dto;

import lombok.Data;

/**
 * 商品销量统计 VO（ES 同步时用）
 *
 * <p><b>💡 为什么销量要单独统计？</b></p>
 * 搜索排序常用"按销量"，销量 = 已支付订单（status IN (1,2,3)）中
 * 该商品所有 SKU 的购买数量之和。
 * 在 ES 文档里冗余一个 salesCount 字段，排序时直接按字段排，不用每次聚合。
 */
@Data
public class SpuSalesVO {

    /** SPU ID */
    private Long spuId;

    /** 销量（已支付订单的购买数量之和） */
    private Integer salesCount;
}
