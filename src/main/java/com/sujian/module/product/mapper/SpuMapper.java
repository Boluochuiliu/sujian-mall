package com.sujian.module.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sujian.module.product.dto.SpuSalesVO;
import com.sujian.module.product.entity.Spu;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * SPU Mapper 接口
 *
 * <p><b>为什么不需要写任何方法？</b></p>
 * MyBatis-Plus 的 BaseMapper<Spu> 已经提供了常用 CRUD 方法：
 * <pre>
 *   insert(spu)              → INSERT INTO spu ...
 *   selectById(id)           → SELECT * FROM spu WHERE id = ?
 *   selectPage(page, wrapper) → SELECT * FROM spu WHERE ... LIMIT offset, size
 *   updateById(spu)          → UPDATE spu SET ... WHERE id = ?
 *   deleteById(id)           → DELETE FROM spu WHERE id = ?
 * </pre>
 *
 * <p><b>什么时候需要自定义方法？</b></p>
 * 只有当 BaseMapper 的方法不够用时，才需要自己写 SQL。
 * 例如：复杂的关联查询、批量更新等。
 *
 * @Mapper 注解让 MyBatis 扫描到这个接口，注册为 Spring Bean
 */
@Mapper  // 告诉 MyBatis 这是一个 Mapper 接口
public interface SpuMapper extends BaseMapper<Spu> {

    /**
     * 统计所有 SPU 的销量（P6 ES 同步用）
     *
     * <p><b>SQL 思路：</b></p>
     * <pre>
     * 销量 = order_item（订单明细）按 spu_id 分组求和 quantity，
     * 但只统计"已支付"的订单（orders.status IN (1,2,3)）——
     * 取消的订单（status=4）不算销量。
     *
     * 为什么 JOIN orders？
     *   order_item 只存了 order_id，不知道订单有没有支付，
     *   需要关联 orders 表过滤掉未支付/已取消的订单。
     * </pre>
     *
     * @return 每个 SPU 的销量列表（无销量的 SPU 不在结果中）
     */
    @Select("SELECT oi.spu_id AS spuId, SUM(oi.quantity) AS salesCount " +
            "FROM order_item oi " +
            "JOIN orders o ON o.id = oi.order_id " +
            "WHERE o.status IN (1, 2, 3) " +
            "GROUP BY oi.spu_id")
    List<SpuSalesVO> selectAllSalesCount();

    /**
     * 统计单个 SPU 的销量（单条 ES 同步时用，比全量统计轻量）
     *
     * @param spuId SPU ID
     * @return 销量，无销量时返回 null
     */
    @Select("SELECT oi.spu_id AS spuId, SUM(oi.quantity) AS salesCount " +
            "FROM order_item oi " +
            "JOIN orders o ON o.id = oi.order_id " +
            "WHERE o.status IN (1, 2, 3) AND oi.spu_id = #{spuId} " +
            "GROUP BY oi.spu_id")
    SpuSalesVO selectSalesCountBySpuId(@Param("spuId") Long spuId);
}
