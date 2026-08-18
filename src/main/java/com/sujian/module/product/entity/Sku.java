package com.sujian.module.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * SKU 实体类（Stock Keeping Unit - 库存量单位）
 *
 * <p><b>什么是 SKU？</b></p>
 * <pre>
 * SKU（Stock Keeping Unit）是库存量单位，是实际销售的最小单位。
 *
 * 以 iPhone 15 为例：
 *   SPU = "iPhone 15"（一个 SPU）
 *   SKU = "iPhone 15 / 256GB / 黑色"（一个 SKU）
 *       SKU = "iPhone 15 / 256GB / 白色"（另一个 SKU）
 *       SKU = "iPhone 15 / 512GB / 黑色"（又一个 SKU）
 *
 * 每个 SKU 有独立的：
 *   - 规格（spec）
 *   - 价格（price）
 *   - 库存（stock）
 *   - 状态（status）
 * </pre>
 *
 * <p><b>为什么 price 用 BigDecimal 而不是 double？</b></p>
 * <pre>
 * ⚠️ 这是初学者最容易踩的坑！
 *
 * double 是二进制浮点数，存在精度问题：
 *   0.1 + 0.2 = 0.30000000000000004  ❌
 *
 * BigDecimal 是精确小数，适合金额计算：
 *   new BigDecimal("0.1").add(new BigDecimal("0.2")) = 0.3  ✅
 *
 * 金融相关字段（金额、价格、积分）一律用 BigDecimal，禁止用 double/float！
 * </pre>
 *
 * <p><b>与 SPU 的关系：</b></p>
 * <pre>
 * spu.id ──────────────────► sku.spu_id
 *   （1个SPU）                    （N个SKU）
 *
 * 查询时通过 spu_id 关联查询
 * </pre>
 *
 * @see Spu 对应的 SPU 实体
 */
@Data
@TableName("sku")
public class Sku {

    /** 主键 ID（自增） */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 所属 SPU 的 ID
     * 外键约束指向 spu.id 表
     */
    private Long spuId;

    /**
     * 规格描述
     * 例如："256GB/黑色"、"M码/白色"
     */
    private String spec;

    /**
     * 原价（非会员价格）
     *
     * <p><b>⚠️ 重要：</b></p>
     * 这里存的是商品原价，不是会员价！
     * 会员折扣价在下单时实时计算，不存数据库。
     * 原因：折扣率随会员等级变化，如果存折扣价，
     * 一旦会员折扣调整，历史订单的价格就错了。
     */
    private BigDecimal price;

    /**
     * 当前库存数量
     *
     * <p><b>⚠️ P2 阶段会用乐观锁扣减：</b></p>
     * UPDATE sku SET stock = stock - ? WHERE id = ? AND stock >= ?
     * 加 AND stock >= ? 是为了防止超卖
     */
    private Integer stock;

    /** 商品图片（可以跟 SPU 共用，也可以每个 SKU 独立） */
    private String image;

    /**
     * 商品状态
     * <ul>
     *   <li>0 = 下架</li>
     *   <li>1 = 上架</li>
     * </ul>
     */
    private Integer status;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
