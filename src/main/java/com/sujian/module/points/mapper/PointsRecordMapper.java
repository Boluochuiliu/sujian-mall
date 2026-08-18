package com.sujian.module.points.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sujian.module.points.entity.PointsRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 积分流水 Mapper
 *
 * <p><b>为什么需要自定义查询方法？</b></p>
 * BaseMapper 只有基础 CRUD，而积分体系需要：
 * <ol>
 *   <li>selectLatestBySource：查某来源最近一条流水（如订单支付发了多少积分）</li>
 *   <li>existsByIdempotent：幂等判断（某笔流水是否已存在）</li>
 * </ol>
 */
@Mapper
public interface PointsRecordMapper extends BaseMapper<PointsRecord> {

    /**
     * 查询某用户、某来源、某业务 ID 的流水记录（取最近一条）
     *
     * <p><b>用途：</b></p>
     * 订单取消时查"该订单支付时发了多少积分"（source='order_pay'），
     * 用于回扣积分。
     *
     * @param userId   用户 ID
     * @param source   来源
     * @param sourceId 业务 ID
     * @return 流水记录（可能为 null）
     */
    @Select("SELECT * FROM points_record WHERE user_id = #{userId} AND source = #{source} " +
            "AND source_id = #{sourceId} ORDER BY id DESC LIMIT 1")
    PointsRecord selectLatestBySource(@Param("userId") Long userId,
                                      @Param("source") String source,
                                      @Param("sourceId") Long sourceId);

    /**
     * 幂等判断：某来源、某业务 ID 是否已有流水
     *
     * <p><b>用途：</b></p>
     * 防止重复回扣/重复返还（超时取消与主动取消并发时只有一方成功）。
     *
     * @param userId   用户 ID
     * @param source   来源
     * @param sourceId 业务 ID
     * @return true=已存在（应跳过）
     */
    @Select("SELECT COUNT(1) FROM points_record WHERE user_id = #{userId} AND source = #{source} " +
            "AND source_id = #{sourceId}")
    boolean existsByIdempotent(@Param("userId") Long userId,
                               @Param("source") String source,
                               @Param("sourceId") Long sourceId);
}
