package com.sujian.module.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sujian.module.product.entity.Sku;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * SKU Mapper 接口
 *
 * <p><b>P1：</b>继承 BaseMapper&lt;Sku&gt;，获得所有基础 CRUD 方法。</p>
 *
 * <p><b>P2：</b>新增乐观锁扣库存方法 deductStock()，解决并发超卖问题。</p>
 *
 * <p><b>⚠️ 为什么扣库存不用 @Version 乐观锁？</b></p>
 * <pre>
 * 调研结论（见 docs/P2技术选型调研.md）：
 * @Version 乐观锁适合"整体替换字段"的场景（改标题、改等级），
 * 不适合"在原值基础上增减"的库存扣减场景，原因：
 *
 *   1. @Version 需要先 SELECT 再 UPDATE（两步），高并发下读到的 stock 可能已过时
 *   2. @Version 只校验版本号，不校验库存是否充足（没有 stock >= n 条件）
 *
 * 正确做法：一条原子 UPDATE 搞定
 *   UPDATE sku SET stock = stock - #{quantity} WHERE id = #{skuId} AND stock >= #{quantity}
 *   - stock = stock - n：数据库原子操作，不需要先读再算
 *   - AND stock >= n：防止扣成负数（超卖）
 *   - 影响行数 = 0 说明库存不足
 * </pre>
 */
@Mapper
public interface SkuMapper extends BaseMapper<Sku> {

    /**
     * 原子扣减库存（防超卖核心方法）
     *
     * <p><b>SQL 解释：</b></p>
     * <pre>
     * UPDATE sku
     * SET    stock = stock - #{quantity}      -- 在原值上减，数据库原子操作
     * WHERE  id = #{skuId}
     *   AND  stock >= #{quantity}              -- ⚠️ 防超卖：库存不足时不更新
     * </pre>
     *
     * <p><b>返回值含义：</b></p>
     * <ul>
     *   <li>返回 1 → 扣减成功（库存充足）</li>
     *   <li>返回 0 → 扣减失败（库存不足，或 SKU 不存在）</li>
     * </ul>
     *
     * <p><b>💡 为什么影响行数能防超卖？</b></p>
     * MySQL 的 UPDATE ... WHERE 是行级原子操作：
     * 两个并发请求同时执行时，数据库串行执行，
     * 第一个执行成功（stock 减少），第二个执行时 stock >= n 条件不满足 → 0 行。
     * 这比"先查后改"安全得多。
     *
     * @param skuId    SKU ID
     * @param quantity 扣减数量
     * @return 影响行数（1=成功，0=库存不足）
     */
    @Update("UPDATE sku SET stock = stock - #{quantity} " +
            "WHERE id = #{skuId} AND stock >= #{quantity}")
    int deductStock(@Param("skuId") Long skuId, @Param("quantity") Integer quantity);

    /**
     * 回滚库存（取消订单时加回库存）
     *
     * <p><b>⚠️ 为什么回滚不需要 stock >= n 条件？</b></p>
     * 扣库存要防"扣成负数"（超卖），所以加条件。
     * 回滚是"加回库存"，只会越加越多，不会出现负数，所以不需要条件。
     *
     * @param skuId    SKU ID
     * @param quantity 回滚数量
     * @return 影响行数
     */
    @Update("UPDATE sku SET stock = stock + #{quantity} WHERE id = #{skuId}")
    int restoreStock(@Param("skuId") Long skuId, @Param("quantity") Integer quantity);
}
