package com.sujian.module.seckill.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sujian.module.seckill.entity.SeckillActivity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 秒杀活动 Mapper 接口
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * SeckillActivityMapper 是秒杀模块的核心数据访问层，负责：
 *   1. 管理端 CRUD：创建/预热/下架/删除秒杀活动
 *   2. 乐观锁状态更新：预热时通过 "AND status=0" 条件防止重复预热
 *   3. 定时清理：活动结束时批量将 status 从 1→2
 *   4. 库存兜底：回滚时 UPDATE available_stock（Redis 是主，DB 是辅）
 *
 * 为什么自定义 SQL 而不全靠 BaseMapper？
 *   BaseMapper 提供的是"无条件"的 UPDATE/DELETE，但秒杀链路的正确性
 *   依赖"条件更新"（optimistic lock）来防止并发问题。
 *   例如预热接口：必须保证只有 status=0 的记录才能被改为 status=1，
 *   否则重复调用预热会导致数据不一致。
 * </pre>
 *
 * <p><b>⚠️ 与 SeckillOrderMapper 的关系：</b></p>
 * <pre>
 * 本 Mapper 只操作 seckill_activity 表。
 * seckill_order 表的增删改由另一个 Mapper（或 Service 直接用 insert/updateById）处理，
 * 因为 spec 要求创建 SeckillOrderConsumer 时才会涉及 order 表操作。
 * </pre>
 */
@Mapper  // 告诉 MyBatis 扫描并注册为 Spring Bean
public interface SeckillActivityMapper extends BaseMapper<SeckillActivity> {

    // ==================== 预热：乐观锁状态更新（核心） ====================

    /**
     * 预热：将活动状态从 0(未开始) 更新为 1(进行中)
     *
     * <p><b>⚠️ 易错点：为什么加 "AND status = 0"？</b></p>
     * <pre>
     * 这是"乐观锁"的最简形式——用数据库行锁替代分布式锁。
     *
     * 不加条件的 UPDATE：
     *   UPDATE seckill_activity SET status = 1 WHERE id = ?
     *   → 两次并发调用都成功，Redis 被写入两次，available_stock 被重置 ❌
     *
     * 加条件的 UPDATE：
     *   UPDATE seckill_activity SET status = 1 WHERE id = ? AND status = 0
     *   → 第一次调用：status=0 满足，UPDATE 成功（影响行数=1）
     *   → 第二次调用：status 已被改为 1，不满足条件，UPDATE 失败（影响行数=0）✅
     *
     * 调用方根据影响行数判断是否预热成功：
     *   rows == 1 → 预热成功，返回 success
     *   rows == 0 → 已被预热/已结束，返回 "活动状态异常"
     *
     * 这比 Redis SETNX 更可靠，因为 DB 是持久化的最终真相来源。
     * </pre>
     *
     * @param id 活动 ID
     * @return 影响行数：1=预热成功，0=预热失败（活动已结束或被他人预热）
     */
    @Update("UPDATE seckill_activity SET status = 1 WHERE id = #{id} AND status = 0")
    int preheatById(@Param("id") Long id);

    // ==================== 活动结束清理（定时任务调用） ====================

    /**
     * 活动结束清理：将所有已到期的进行中活动标记为已结束
     *
     * <p><b>💡 为什么不用 Java 循环一个个查？</b></p>
     * <pre>
     * 错误做法（N+1 问题）：
     *   List<SeckillActivity> list = listByStatus(1);
     *   for (SeckillActivity activity : list) {
     *       updateStatus(activity.getId(), 2);  // 每个都发一次 SQL
     *   }
     *
     * 正确做法（批量更新）：
     *   UPDATE seckill_activity SET status = 2
     *   WHERE end_time &lt;= NOW() AND status = 1
     *   → 一条 SQL 搞定，数据库内部批量处理，性能更好
     * </pre>
     *
     * <p><b>⚠️ 为什么条件是 "end_time <= NOW() AND status = 1"？</b></p>
     * <pre>
     * 只选 status=1（进行中）的活动：
     *   - status=0 的活动还没开始，不需要清理（等它自然开始或被管理员手动关闭）
     *   - status=2 的活动已经结束了，不需要重复操作
     *
     * end_time <= NOW()：
     *   只清理那些 endTime 已过但状态仍为 1 的"漏网"活动，
     *   保证定时任务幂等（重复执行不会出错）。
     * </pre>
     *
     * @return 影响行数：被清理的活动数量
     */
    @Update("UPDATE seckill_activity SET status = 2 " +
            "WHERE end_time &lt;= NOW() AND status = 1")
    int endCleanup();

    // ==================== 库存兜底更新（超时取消/建单失败回滚） ====================

    /**
     * 减少可用库存（正常抢购成功时，Redis DECR 的同时 DB 也同步扣减，作为审计兜底）
     *
     * <p><b>⚠️ 注意：这不是主流程！</b></p>
     * <pre>
     * 主流程库存扣减完全在 Redis 中完成（DECR seckill:stock:{id}），
     * DB 的 available_stock 仅在以下场景更新：
     *   1. 预热时：available_stock = total_stock（初始化）
     *   2. 超时取消时：available_stock += 1（回滚）
     *   3. 活动结束清理时：available_stock = 0（清零）
     *
     * 这里提供一个 decrease 方法是为了将来可能的审计需求，
     * 正常秒杀链路中不建议每次抢购都更新 DB（性能瓶颈）。
     * </pre>
     *
     * @param id 活动 ID
     * @return 影响行数
     */
    @Update("UPDATE seckill_activity SET available_stock = available_stock - 1 WHERE id = #{id}")
    int decreaseAvailableStock(@Param("id") Long id);

    /**
     * 增加可用库存（超时取消时回滚）
     *
     * <p><b>⚠️ 易错点：回滚时不需要 "available_stock >= 0" 条件</b></p>
     * <pre>
     * 扣库存时要防超卖（AND stock >= n），但回滚不需要这个条件：
     *   - 扣库存：stock = stock - n，可能扣成负数 → 加条件
     *   - 回滚库存：stock = stock + 1，只会增加，不可能负数 → 不加条件
     *
     * 另外，回滚操作由 MQ Consumer 串行执行（一个订单一个消息），
     * 不存在并发回滚同一个 activity 的问题，所以不需要乐观锁条件。
     * </pre>
     *
     * @param id 活动 ID
     * @return 影响行数
     */
    @Update("UPDATE seckill_activity SET available_stock = available_stock + 1 WHERE id = #{id}")
    int increaseAvailableStock(@Param("id") Long id);

    // ==================== 查询接口 ====================

    /**
     * 查询进行中的秒杀活动列表（供前端展示）
     *
     * <p><b>💡 为什么只查 status=1？</b></p>
     * <pre>
     * 前端只需要展示"可抢"的活动：
     *   - status=0（未开始）：用户看不到，避免提前泄露信息
     *   - status=2（已结束）：库存已清空，无展示意义
     *
     * 定时任务会在 end_time 到达后自动将 status 从 1→2，
     * 所以正常情况下不会遗漏"刚好结束"的活动。
     * </pre>
     *
     * @param page 分页参数（MyBatis-Plus 自动处理 LIMIT）
     * @return 活动分页结果
     */
    @Select("SELECT * FROM seckill_activity WHERE status = 1 ORDER BY start_time ASC")
    IPage<SeckillActivity> listActive(Page<SeckillActivity> page);

    /**
     * 查询指定状态的活动列表（供管理端使用）
     *
     * <p><b>💡 为什么管理端需要按状态筛选？</b></p>
     * <pre>
     * 管理员需要查看所有活动（包括已结束、未开始的），
     * 所以要支持 status=0/1/2 三种状态的查询，方便管理和排查问题。
     * </pre>
     *
     * @param page   分页参数
     * @param status 活动状态：null=全部，0=未开始，1=进行中，2=已结束
     * @return 活动分页结果
     */
    @Select("SELECT * FROM seckill_activity " +
            "<where>" +
            "  <if test='status != null'>AND status = #{status}</if>" +
            "</where> " +
            "ORDER BY created_at DESC")
    IPage<SeckillActivity> adminList(Page<SeckillActivity> page, @Param("status") Integer status);

    /**
     * 根据 ID 查询活动（含所有状态，不分逻辑删除）
     *
     * <p><b>💡 为什么不用 BaseMapper.selectById？</b></p>
     * <pre>
     * BaseMapper.selectById 完全等价于这个方法，
     * 但这里显式写出 SQL 是为了让后续扩展更清晰（比如加 JOIN spu 表）。
     * 当前实现保持简单，未来如需 JOIN 可以直接修改此 SQL。
     * </pre>
     *
     * @param id 活动 ID
     * @return 活动实体，不存在时返回 null
     */
    @Select("SELECT * FROM seckill_activity WHERE id = #{id}")
    SeckillActivity selectById(@Param("id") Long id);

    // ==================== 管理端状态修改 ====================

    /**
     * 管理员手动修改活动状态（如下架）
     *
     * <p><b>⚠️ 易错点：管理员操作是否需要乐观锁？</b></p>
     * <pre>
     * 不需要。管理员操作是低频管理行为，由特权用户触发，
     * 并发概率极低，直接无条件 UPDATE 即可。
     * 如果需要记录操作日志，可以在 Service 层加事务保证原子性。
     *
     * 对比预热接口的乐观锁：
     *   预热：高并发场景（多用户同时预热？）→ 需要乐观锁
     *   管理员操作：低频场景（只有一个管理员）→ 不需要乐观锁
     * </pre>
     *
     * @param id     活动 ID
     * @param status 目标状态（0=未开始，1=进行中，2=已结束）
     * @return 影响行数
     */
    @Update("UPDATE seckill_activity SET status = #{status} WHERE id = #{id}")
    int updateStatus(@Param("id") Long id, @Param("status") Integer status);

    // ==================== 管理端基础 CRUD（继承自 BaseMapper） ====================

    /**
     * 插入活动（管理端创建时调用）
     *
     * <p><b>💡 创建时的初始值：</b></p>
     * <pre>
     * 创建活动后，默认状态为 status=0（未开始），available_stock=total_stock。
     * 此时不能抢购（status!=1），必须等管理员调用预热接口。
     *
     * 推荐调用方式（Service 层）：
     *   SeckillActivity activity = new SeckillActivity();
     *   activity.setSpuId(request.getSpuId());
     *   activity.setSkuId(request.getSkuId());
     *   activity.setActivityName(request.getActivityName());
     *   activity.setSeckillPrice(request.getSeckillPrice());
     *   activity.setTotalStock(request.getTotalStock());
     *   activity.setAvailableStock(request.getTotalStock());  // 初始库存 = 总库存
     *   activity.setStartTime(request.getStartTime());
     *   activity.setEndTime(request.getEndTime());
     *   activity.setStatus(0);  // 未开始
     *   mapper.insert(activity);  // MyBatis-Plus 自动回填 id
     * </pre>
     *
     * <p><b>⚠️ 注意：</b>此方法继承自 BaseMapper，无需重复声明。
     * 上面注释仅为说明业务语义。</p>
     */

    /**
     * 删除活动（管理端下架时调用，物理删除）
     *
     * <p><b>⚠️ 易错点：物理删除 vs 逻辑删除</b></p>
     * <pre>
     * 秒杀活动不支持逻辑删除（status 字段已用作状态机，不能复用为删除标记）。
     * 删除时必须物理删除整行记录，确保：
     *   1. 删除后 selectById 返回 null，预热接口报"活动不存在"
     *   2. 删除后 Redis Key（seckill:stock:{id} / seckill:user:{id}）
     *      应在 Service 层一并清理，避免僵尸 Key 占用内存
     *
     * 调用建议（Service 层）：
     *   // 1. 检查活动是否存在且未开始（避免删除进行中的活动导致用户投诉）
     *   SeckillActivity activity = mapper.selectById(id);
     *   if (activity == null) throw new BizException("活动不存在");
     *   if (activity.getStatus() == 1) throw new BizException("进行中的活动不能删除");
     *
     *   // 2. 清理 Redis（顺序很重要：先清 Redis 再删 DB）
     *   redisTemplate.delete(SECKILL_STOCK_PREFIX + id);
     *   redisTemplate.delete(SECKILL_USER_PREFIX + id);
     *
     *   // 3. 物理删除 DB 记录
     *   mapper.deleteById(id);
     * </pre>
     *
     * <p><b>⚠️ 注意：</b>此方法继承自 BaseMapper，无需重复声明。
     * 上面注释仅为说明业务语义。</p>
     */

    /**
     * 更新活动（管理端修改活动时调用）
     *
     * <p><b>⚠️ 易错点：更新时不要修改 status 字段</b></p>
     * <pre>
     * 如果用 updateById(activity)，而 activity 对象中 status 字段不为 null，
     * MyBatis-Plus 会把 status 也更新掉，可能导致状态机被意外篡改。
     *
     * 正确做法：只更新允许修改的字段，或使用 LambdaUpdateWrapper：
     *   mapper.update(null, new LambdaUpdateWrapper<SeckillActivity>()
     *       .eq(SeckillActivity::getId, id)
     *       .set(SeckillActivity::getActivityName, newName)
     *       .set(SeckillActivity::getSeckillPrice, newPrice));
     * </pre>
     *
     * <p><b>⚠️ 注意：</b>此方法继承自 BaseMapper，无需重复声明。
     * 上面注释仅为说明业务语义。</p>
     */
}
