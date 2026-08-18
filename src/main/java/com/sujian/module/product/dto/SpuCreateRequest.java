package com.sujian.module.product.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * SPU 创建请求 DTO
 *
 * <p><b>使用场景：</b></p>
 * 管理员创建商品时使用，需要同时传入 SPU 信息和 SKU 列表。
 *
 * <p><b>字段说明：</b></p>
 * <ul>
 *   <li>name：商品名称（必填）</li>
 *   <li>categoryId：类目 ID（可选，暂时用 Long）</li>
 *   <li>description：商品描述（可选）</li>
 *   <li>image：商品主图 URL（可选）</li>
 *   <li>skus：SKU 列表，至少需要一个 SKU</li>
 * </ul>
 *
 * <p><b>为什么用 @Valid 校验？</b></p>
 * Controller 层用 @Valid 注解触发 JSR-303 校验，
 * 校验失败会自动抛出 MethodArgumentNotValidException，
 * 由 GlobalExceptionHandler 统一处理返回错误信息。
 */
@Data
public class SpuCreateRequest {

    /** 商品名称（必填，不能为空） */
    @NotBlank(message = "商品名称不能为空")
    private String name;

    /** 类目 ID（可选） */
    private Long categoryId;

    /** 商品描述（可选） */
    private String description;

    /** 商品主图（可选） */
    private String image;

    /**
     * 商品状态（更新时使用）
     * <ul>
     *   <li>0 = 下架</li>
     *   <li>1 = 上架</li>
     * </ul>
     * 创建时不传，由服务端默认设为 1（上架）
     */
    private Integer status;

    /**
     * SKU 列表
     * <p><b>⚠️ 至少需要一个 SKU</b></p>
     */
    private List<SkuCreateRequest> skus;

    /**
     * SKU 创建请求 DTO
     */
    @Data
    public static class SkuCreateRequest {

        /**
         * SKU ID（更新时使用，创建时为 null）
         * <p>更新接口需要此字段来精确匹配要修改的 SKU</p>
         */
        private Long id;

        /** 规格描述，如："256GB/黑色" */
        @NotBlank(message = "SKU规格不能为空")
        private String spec;

        /**
         * 商品原价
         *
         * <p><b>⚠️ 必须大于 0</b></p>
         */
        @NotNull(message = "价格不能为空")
        private BigDecimal price;

        /**
         * 初始库存
         *
         * <p><b>⚠️ 必须 >= 0</b></p>
         */
        @NotNull(message = "库存不能为空")
        private Integer stock;

        /** SKU 图片（可选，不传则用 SPU 主图） */
        private String image;
    }
}
