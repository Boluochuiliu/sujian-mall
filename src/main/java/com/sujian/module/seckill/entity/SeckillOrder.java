package com.sujian.module.seckill.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 秒杀订单实体类
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * seckill_order 表是秒杀链路的"中转记录"，记录每一个抢购成功的用户请求。
 *
 * 为什么需要这张表？
 *   抢购（Lua脚本）只做了两件事：扣 Redis 库存 + 标记用户已购。
 *   但"扣库存成功"≠"订单创建成功"——网络抖动、消费者失败都可能导致用户白抢。
 *   seckill_order 记录了"用户抢购成功"这一事件，由 Consumer 异步写入正式订单。
 *
 * 与普通订单（orders 表）的关系：
 *   seckill_order.order_id → orders.id（NULL = 尚未创建正式订单）
 *   当 Consumer 完成建单后，order_id 被回填，status 改为 1（已创建）
 *
 * 状态机（⚠️ 核心，与超时取消逻辑紧密联动）：
 *   0(待创建) → 1(已创建) → 2(已取消)
 *                  ↑
 *           超时未支付 → Consumer 取消 → status=2
 *           建单失败   → rollback     → status=2
 * </pre>
 *
 * <p><b>与普通订单的区别：</b></p>
 * <pre>
 * 普通订单流程：下单 → 直接写 orders 表 → 发延迟 MQ
 * 秒杀订单流程：抢购(Lua) → 写 seckill_order(status=0) → 异步Consumer建单 → 写 orders + 回写字段
 *
 * 秒杀链路必须多一层 seckill_order，原因：
 *   1. Lua 脚本执行在 Redis 层，事务边界不覆盖 DB，需要一张"异步建单"的中间表
 *   2. 建单失败时，需要知道"哪个 activity_id / user_id"来回滚 Redis 库存
 *   3. 前端查询"我的秒杀订单"时，直接从这张表查，不需要 JOIN orders
 * </pre>
 *
 * <p><b>与数据库表的对应关系：</b></p>
 * <pre>
 * 字段名            数据库列名          类型        说明
 * ──────────────────────────────────────────────────────────
 * id                id                 BIGINT     主键，自增
 * activityId        activity_id        BIGINT     所属秒杀活动 ID（外键）
 * userId            user_id            BIGINT     抢购用户 ID
 * skuId             sku_id             BIGINT     秒杀的 SKU ID（快照，建单时用）
 * seckillPrice      seckill_price      DECIMAL    秒杀价（快照，建单时用）
 * orderId           order_id           BIGINT     NULL=待创建，非空=已创建正式订单
 * status            status             TINYINT    0=待创建 1=已创建 2=已取消
 * </pre>
 */
@Data
@TableName("seckill_order")
public class SeckillOrder {

    /**
     * 主键 ID（自增）
     *
     * <p><b>💡 为什么用 AUTO 而不是雪花算法？</b></p>
     * 秒杀订单由 Consumer 异步写入，单线程顺序处理，无需分布式 ID，
     * 数据库自增主键最简单可靠，也便于后续排查日志。
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 所属秒杀活动 ID
     *
     * <p><b>💡 为什么关联 activity 而不是 spu/sku 直接关联？</b></p>
     * 秒杀活动是独立的管理单元（有时间窗口、独立库存、独立价格）。
     * 通过 activity_id 可以：
     *   1. 快速定位这场秒杀活动
     *   2. 通过 activity 反查 spu/sku（一对多关系：一场秒杀只涉及一个 SKU）
     *   3. 超时取消时，通过 activity_id 回滚 Redis 库存
     */
    private Long activityId;

    /**
     * 抢购用户 ID
     *
     * <p><b>⚠️ 唯一索引 uk_activity_user (activity_id, user_id) 的作用：</b></p>
     * <pre>
     * 虽然 Lua 脚本里用 SADD 防了 Redis 重复购买，
     * 但 DB 层也要有唯一索引兜底（防止极端情况下 Lua 未执行到 SADD 就写入 DB）。
     *
     * 正常流程（Consumer 插入时）：
     *   INSERT INTO seckill_order (activity_id, user_id, ...) VALUES (...)
     *   → 如果 INSERT 抛 DuplicateKeyException → 说明用户已参与过 → 直接返回 success=false
     *
     * 注意：这里不做"先查后插"，而是直接 INSERT，利用唯一索引保证原子性。
     * </pre>
     */
    private Long userId;

    /**
     * 秒杀的 SKU ID
     *
     * <p><b>💡 为什么要把 skuId 存进这张表（而不是从 activity 关联查）？</b></p>
     * <pre>
     * 这是"数据快照"的设计思想：
     *   - 秒杀活动可能结束后被删除/修改
     *   - SKU 可能被下架或改价
     *   - 为了查询历史秒杀订单时能拿到准确的 SKU 信息，需要把当时的 skuId 和 seckillPrice 都存下来
     *
     * 类比：电商订单里的 order_item 也要存当时的 price，而不是实时查 spu.price
     * </pre>
     */
    private Long skuId;

    /**
     * 秒杀价格（快照）
     *
     * <p><b>⚠️ 金额为什么用 BigDecimal？</b></p>
     * <pre>
     * ⚠️ 见商品文档：金额永远不要用 double/float！
     * double 是二进制浮点数，存在精度问题：
     *   0.1 + 0.2 = 0.30000000000000004  ❌
     *
     * BigDecimal 是精确小数，适合金融计算：
     *   new BigDecimal("99.99").compareTo(new BigDecimal("99.99")) == 0  ✅
     *
     * seckillPrice 是从活动时取出的，需要原样存入，用于：
     *   1. 前端展示"秒杀价"
     *   2. Consumer 建单时写入 orders.total_amount
     *   3. 取消时退款金额计算
     * </pre>
     */
    private BigDecimal seckillPrice;

    /**
     * 关联的正式订单 ID
     *
     * <p><b>⚠️ 这个字段是异步回填的！</b></p>
     * <pre>
     * 插入 seckill_order 时，order_id = NULL（status=0，待创建）
     * Consumer 建完正式订单后，UPDATE seckill_order SET order_id=?, status=1
     *
     * 为什么不在插入时就填？
     *   因为秒杀抢到的瞬间，正式订单还不存在——需要等 Consumer 异步走
     *   "查SKU → 插orders → 插order_item → 回写字段"这条链路。
     *
     * 超时取消时，通过 order_id 可以：
     *   1. 查询 orders 表把状态改为已取消
     *   2. 回滚 Redis 秒杀库存
     * </pre>
     */
    private Long orderId;

    /**
     * 秒杀订单状态
     * <ul>
     *   <li>0 = 待创建（Consumer 尚未建单，或建单中）</li>
     *   <li>1 = 已创建（Consumer 已成功建单，order_id 已回填）</li>
     *   <li>2 = 已取消（超时未支付 / Consumer 建单失败）</li>
     * </ul>
     *
     * <p><b>⚠️ 状态流转的三个关键路径：</b></p>
     * <pre>
     * 路径1（正常建单）：
     *   0 → 1：Consumer 插完 orders + order_item 后 UPDATE order_id=?, status=1
     *
     * 路径2（超时取消）：
     *   1 → 2：OrderTimeoutConsumer.rollbackStock() 查到 seckill_order
     *          WHERE order_id=?，若存在则 INCR Redis 库存 + UPDATE status=2
     *
     * 路径3（建单失败回滚）：
     *   0 → 2：Consumer 抛异常时 catch 块 UPDATE status=2 + INCR Redis 库存
     * </pre>
     *
     * <p><b>💡 为什么要区分 0 和 2？</b></p>
     * <pre>
     * status=0 表示"订单还在处理中"，不应该触发超时取消。
     * 如果 Consumer 还没执行完，OrderTimeoutConsumer 就查到这条记录，
     * 会错误地回滚库存。
     *
     * 所以超时取消的条件是：order_id 非空 AND status=1
     * （即只有正式订单已经创建成功，才需要回滚）
     * </pre>
     */
    private Integer status;

    /** 创建时间（数据库 DEFAULT CURRENT_TIMESTAMP） */
    private LocalDateTime createdAt;

    /** 更新时间（数据库 ON UPDATE CURRENT_TIMESTAMP） */
    private LocalDateTime updatedAt;
}
