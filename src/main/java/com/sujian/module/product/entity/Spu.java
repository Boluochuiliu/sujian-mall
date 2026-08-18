package com.sujian.module.product.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * SPU 实体类（Standard Product Unit - 标准产品单位）
 *
 * <p><b>什么是 SPU？</b></p>
 * <pre>
 * SPU（Standard Product Unit）是标准化产品单位。
 * 例如："iPhone 15" 是一个 SPU，它有以下信息：
 *   - 产品名称、描述、主图、类目
 *   - 这些是多个 SKU 共享的信息
 *
 * 对比 SKU：
 *   SPU = 产品模型（描述、图片、类目）
 *   SKU = 具体销售单位（规格、库存、价格）
 * </pre>
 *
 * <p><b>与数据库表的对应关系：</b></p>
 * SPU 实体 → spu 表
 *
 * @see Sku 同一 package 下，每个 SPU 下有多个 SKU
 */
@Data
@TableName("spu")  // 指定对应的数据库表名
public class Spu {

    /**
     * 主键 ID（自增）
     * MyBatis-Plus 会自动填充（见 application.yml 配置 id-type: auto）
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 商品名称 */
    private String name;

    /**
     * 类目 ID
     * 暂时用 Long 类型，P6 ES 搜索阶段会完善类目结构
     */
    private Long categoryId;

    /** 商品描述（富文本或纯文本） */
    private String description;

    /** 商品主图 URL */
    private String image;

    /**
     * 商品状态（同时也是逻辑删除标记）
     * <ul>
     *   <li>0 = 下架 / 已删除（用户不可见）</li>
     *   <li>1 = 上架（正常销售）</li>
     * </ul>
     *
     * <p><b>⚠️ @TableLogic 的作用：</b></p>
     * <pre>
     * 加上此注解后，MyBatis-Plus 会自动将 delete/update 操作转为逻辑删除：
     *   deleteById(id)       → UPDATE spu SET status = 0 WHERE id = ? AND status = 1
     *   selectList(wrapper)  → 自动追加 AND status != 0（排除已删除记录）
     *
     * 效果等同于 application.yml 中的：
     *   logic-delete-field: deleted
     *   logic-delete-value: 1
     *   logic-not-delete-value: 0
     *
     * 但注意：yml 配置的是字段名 deleted，而本表用 status 作为逻辑删除字段，
     * 所以改用 @TableLogic 注解更灵活（可以指定 value/notValue）。
     * </pre>
     */
    @TableLogic(value = "1", delval = "0")  // ⚠️ value=未删除值, delval=删除值
    private Integer status;

    /** 创建时间（由数据库默认值 CURRENT_TIMESTAMP 自动填充） */
    private LocalDateTime createdAt;

    /** 更新时间（由数据库 ON UPDATE CURRENT_TIMESTAMP 自动更新） */
    private LocalDateTime updatedAt;
}
