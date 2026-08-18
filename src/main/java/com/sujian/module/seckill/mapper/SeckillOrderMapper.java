package com.sujian.module.seckill.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sujian.module.seckill.entity.SeckillOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 秒杀订单 Mapper 接口
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * SeckillOrderMapper 负责 seckill_order 表的数据访问。
 * 这张表是秒杀链路的"中转记录表"，它的职责是：
 *   1. Consumer 异步建单时 INSERT（status=0，待创建）
 *   2. Consumer 建单成功后 UPDATE order_id + status=1
 *   3. 超时取消时通过 order_id 查到记录，回滚 Redis 库存 + UPDATE status=2
 *   4. 前端查询"我的秒杀订单"时，直接查这张表（不需要 JOIN orders）
 *
 * 与普通订单表（orders）的区别：
 *   - orders：普通下单流程的正式订单表
 *   - seckill_order：秒杀异步建单的中间表，记录"抢购成功但尚未建单"的状态
 *
 * ⚠️ 注意：本 Mapper 不做库存扣减操作（库存完全走 Redis），
 * 只负责 seckill_order 表的状态流转和记录查询。
 * </pre>
 */
@Mapper
public interface SeckillOrderMapper extends BaseMapper<SeckillOrder> {

    // ==================== 超时取消：查询关联的秒杀订单 ====================

    /**
     * 根据正式订单 ID 查询秒杀订单记录
     *
     * <p><b>⚠️ 易错点：这是 OrderTimeoutConsumer 回滚秒杀库存的入口！</b></p>
     * <pre>
     * 流程说明：
     *   普通订单超时取消时，OrderTimeoutConsumer.rollbackStock() 会调用此方法：
     *     SeckillOrder seckillOrder = mapper.selectByOrderId(orderId);
     *     if (seckillOrder != null) {
     *         // 说明这个订单是秒杀订单，需要额外回滚秒杀库存
     *         redisTemplate.opsForValue().increment("seckill:stock:" + activityId, 1);
     *         mapper.increaseAvailableStock(activityId);
     *         mapper.updateStatusByOrderId(orderId, 2);
     *     }
     *
     * ⚠️ 为什么用 order_id 查而不是 activity_id？
     *   因为 OrderTimeoutConsumer 只持有 orderId（来自 MQ 消息），
     *   不知道 activity_id，必须通过 order_id 反查。
     * </pre>
     *
     * @param orderId 正式订单 ID（orders.id）
     * @return 秒杀订单记录，不存在则返回 null
     */
    @Select("SELECT * FROM seckill_order WHERE order_id = #{orderId} LIMIT 1")
    SeckillOrder selectByOrderId(@Param("orderId") Long orderId);

    // ==================== 超时取消：更新状态为已取消 ====================

    /**
     * 将秒杀订单状态更新为已取消（status=2）
     *
     * <p><b>⚠️ 易错点：必须加 status=1 条件，防止重复取消！</b></p>
     * <pre>
     * 不加条件的 UPDATE：
     *   UPDATE seckill_order SET status=2 WHERE order_id=?
     *   → 如果用户已经手动取消了订单，再次触发超时取消也会成功执行，
     *     导致 Redis 库存被 INCR 两次 → 库存虚增 ❌
     *
     * 加条件的 UPDATE（正确做法）：
     *   UPDATE seckill_order SET status=2 WHERE order_id=? AND status=1
     *   → 只有 status=1（已创建）的记录才能被取消，已取消的记录不受影响 ✅
     *
     * 这与普通订单的 updateTimeoutCancel() 设计思路一致（乐观锁条件更新）。
     * </pre>
     *
     * @param orderId 正式订单 ID
     * @return 影响行数：1=取消成功，0=订单状态已变（已被取消或尚未创建）
     */
    @Update("UPDATE seckill_order SET status = 2 WHERE order_id = #{orderId} AND status = 1")
    int updateStatusByOrderId(@Param("orderId") Long orderId);

    // ==================== 查询接口：我的秒杀订单 ====================

    /**
     * 查询当前用户的所有秒杀订单
     *
     * <p><b>💡 为什么直接查 seckill_order 而不是 JOIN orders？</b></p>
     * <pre>
     * 前端"我的秒杀订单"页面展示的是抢购记录，
     * 包括：秒杀价、活动名称、订单状态。
     *
     * seckill_order 表本身就存储了 seckillPrice（快照），
     * 直接查这张表就能拿到所有必要信息，不需要 JOIN orders 表。
     * 即使 order_id 为 NULL（建单失败），也能看到"抢购成功但建单失败"的记录。
     *
     * 排序：按创建时间倒序，最新的抢购记录排在最前面。
     * </pre>
     *
     * @param userId 当前用户 ID
     * @return 秒杀订单列表
     */
    @Select("SELECT * FROM seckill_order WHERE user_id = #{userId} ORDER BY created_at DESC")
    List<SeckillOrder> listByUserId(@Param("userId") Long userId);

    // ==================== 活动维度查询（供管理端统计） ====================

    /**
     * 查询指定活动的全部秒杀订单
     *
     * <p><b>💡 用途：</b></p>
     * <pre>
     * 管理员查看某场秒杀活动的参与情况时调用：
     *   - 统计已售出数量（status=1 的记录数）
     *   - 排查异常订单（status=0 的记录可能是建单失败的孤儿记录）
     * </pre>
     *
     * @param activityId 活动 ID
     * @return 该活动的秒杀订单列表
     */
    @Select("SELECT * FROM seckill_order WHERE activity_id = #{activityId} ORDER BY created_at DESC")
    List<SeckillOrder> listByActivityId(@Param("activityId") Long activityId);

    // ==================== 批量状态更新（活动结束清理） ====================

    /**
     * 将指定活动的所有未取消秒杀订单标记为已取消
     *
     * <p><b>⚠️ 易错点：为什么只更新 status=0 和 status=1 的记录？</b></p>
     * <pre>
     * 活动结束时，可能还有：
     *   - status=0（建单失败/孤儿记录）→ 应该取消
     *   - status=1（已建单但未支付）→ 应该取消
     *   - status=2（已取消）→ 不需要重复操作
     *
     * 条件：status IN (0, 1)，排除已经 status=2 的记录。
     *
     * ⚠️ 注意：活动结束清理是低频操作（每分钟执行一次检查），
     * 这里的性能不是关键瓶颈，主要保证语义正确即可。
     * </pre>
     *
     * @param activityId 活动 ID
     * @return 影响行数
     */
    @Update("UPDATE seckill_order SET status = 2 WHERE activity_id = #{activityId} AND status IN (0, 1)")
    int cancelByActivityId(@Param("activityId") Long activityId);
}
