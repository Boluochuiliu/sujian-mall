package com.sujian.module.seckill.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 秒杀活动实体类
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * seckill_activity 表是秒杀模块的核心主表，记录每一场秒杀活动的元数据。
 *
 * 与商品表（spu/sku）的关系：
 *   seckill_activity.spu_id  →  spu.id     （共享商品信息）
 *   seckill_activity.sku_id  →  sku.id     （指定具体抢购的 SKU）
 *
 * 库存管理策略（P3 核心设计）：
 *   - total_stock：活动创建时写入，表示本场秒杀的总可售数量（不可变）
 *   - available_stock：DB 中的剩余量，作为"最后一道防线"
 *   - Redis seckill:stock:{id}：预热时从 available_stock 拷贝，实际扣减走 Redis
 *   - 原因：DB UPDATE 在高并发下成为瓶颈，Redis DECR 可承受万级 QPS
 * </pre>
 *
 * <p><b>状态机（⚠️ 重要，后续预热/结束清理都依赖此字段）：</b></p>
 * <pre>
 *   0(未开始) ──预热成功──► 1(进行中) ──定时任务到达end_time──► 2(已结束)
 *       ↑                                                        |
 *       └────────────── 手动下架/管理员操作 ───────────────────────┘
 * </pre>
 *
 * <p><b>与数据库表的对应关系：</b></p>
 * <pre>
 * 字段名              数据库列名          类型        说明
 * ─────────────────────────────────────────────────────────────
 * id                  id                 BIGINT     主键，自增
 * spuId               spu_id             BIGINT     所属 SPU ID
 * skuId               sku_id             BIGINT     参与秒杀的 SKU ID
 * activityName        activity_name      VARCHAR    活动名称（如"双11限时秒杀"）
 * seckillPrice        seckill_price      DECIMAL    秒杀价（原价 × 折扣率）
 * totalStock          total_stock        INT        活动总库存（预热时写入 Redis）
 * availableStock      available_stock    INT        DB 剩余库存（兜底校验用）
 * startTime           start_time         DATETIME   活动开始时间
 * endTime             end_time           DATETIME   活动结束时间
 * status              status             TINYINT    0=未开始 1=进行中 2=已结束
 * </pre>
 */
@Data
@TableName("seckill_activity")
public class SeckillActivity {

    /**
     * 主键 ID（自增）
     *
     * <p><b>💡 为什么用 AUTO 而不是 ASSIGN_ID？</b></p>
     * 秒杀活动由管理员创建，无需分布式 ID，数据库自增主键最简单可靠。
     * 如果未来需要分库分表，再切换为雪花算法。
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 所属 SPU 的 ID
     *
     * <p><b>💡 为什么不直接存 spuName？</b></p>
     * 数据库遵循第三范式，只存外键。商品名称等展示信息在查询时
     * 通过 JOIN spu 表或单独查询 spu 获取，避免数据冗余和不一致。
     * 前端 VO（SeckillActivityVO）会在查询时拼接 spuName/spuImage。
     */
    private Long spuId;

    /**
     * 参与秒杀的 SKU ID
     *
     * <p><b>⚠️ 为什么只关联一个 SKU？</b></p>
     * 一场秒杀活动只针对一个 SKU 的某个规格进行限量抢购。
     * 如果同一 SPU 有多个 SKU 参与秒杀，应创建多个活动记录。
     */
    private Long skuId;

    /**
     * 活动名称
     *
     * <p><b>示例：</b>"618手机秒杀"、"双11限时特惠"</p>
     */
    private String activityName;

    /**
     * 秒杀价格
     *
     * <p><b>💡 金额为什么用 BigDecimal？</b></p>
     * <pre>
     * ⚠️ 见商品文档：金额永远不要用 double/float！
     * double 是二进制浮点数，存在精度问题：
     *   0.1 + 0.2 = 0.30000000000000004  ❌
     *
     * BigDecimal 是精确小数，适合金融计算：
     *   new BigDecimal("99.99").compareTo(new BigDecimal("99.99")) == 0  ✅
     *
     * 所有涉及金额的字段：seckillPrice、totalAmount、payAmount 等都必须是 BigDecimal。
     * </pre>
     */
    private BigDecimal seckillPrice;

    /**
     * 活动总库存（创建时写入，全程不可变）
     *
     * <p><b>💡 为什么需要 total_stock 这个字段？</b></p>
     * <pre>
     * available_stock 是"当前剩余"，随时变化；
     * total_stock 是"初始总量"，永不变。
     * 用途：
     *   1. 前端展示"已售出 X / 总共 Y"
     *   2. 活动结束清理时，可用于日志记录
     *   3. 风控场景：检测是否异常补库存
     * </pre>
     */
    private Integer totalStock;

    /**
     * DB 中剩余的秒杀库存（兜底校验）
     *
     * <p><b>⚠️ 核心设计：DB 库存与 Redis 库存的双轨制</b></p>
     * <pre>
     * 正常情况（预热后）：
     *   Redis seckill:stock:{id} = available_stock（两者初始值相同）
     *   抢购时：只更新 Redis（DECR），不更新 DB
     *
     *   超时取消时：Redis INCR + DB UPDATE available_stock += 1
     *
     * 为什么不全走 Redis？
     *   1. Redis 可能宕机/数据丢失，DB 是持久化保障
     *   2. 活动结束/管理端查看时，DB 是权威数据源
     *   3. Lua 脚本做最终兜底：Redis DECR 成功后，DB 库存也应同步减
     *
     * ⚠️ 注意：这里存的值是"理论剩余"，可能与 Redis 有短暂不一致，
     *   以 Redis 为准，DB 仅作审计和兜底。
     * </pre>
     */
    private Integer availableStock;

    /**
     * 活动开始时间
     *
     * <p><b>⚠️ 抢购接口的时间校验：</b></p>
     * <pre>
     * 校验逻辑（Lua 或 Service 层）：
     *   if now < startTime → 活动未开始，返回"活动未开始"
     *   if now > endTime   → 活动已结束，返回"活动已结束"
     *
     * 为什么不把时间校验放在 Lua 里？
     *   因为 Lua 脚本执行环境里没有"当前时间"变量（Redis 不支持实时时间），
     *   时间校验必须在 Java 层先做，再通过 Redis 做库存校验。
     * </pre>
     */
    private LocalDateTime startTime;

    /**
     * 活动结束时间
     *
     * <p><b>💡 定时任务如何利用此字段？</b></p>
     * <pre>
     * @Scheduled(cron="0 0 * * * ?") 每分钟执行一次：
     *   SELECT * FROM seckill_activity
     *   WHERE end_time &lt;= NOW() AND status = 1
     *
     * 找到所有已到期但状态仍为"进行中"的活动，执行清理：
     *   1. Redis SET seckill:stock:{id} 0  （库存清零）
     *   2. Redis DEL seckill:user:{id}      （清除已购用户集合）
     *   3. DB UPDATE status = 2             （改为已结束）
     * </pre>
     */
    private LocalDateTime endTime;

    /**
     * 活动状态
     * <ul>
     *   <li>0 = 未开始（创建活动后，预热前的中间状态）</li>
     *   <li>1 = 进行中（预热成功，可接受抢购请求）</li>
     *   <li>2 = 已结束（定时任务清理，或管理员手动关闭）</li>
     * </ul>
     *
     * <p><b>⚠️ 状态流转的唯一正确路径：</b></p>
     * <pre>
     * 0 → 1：POST /api/admin/seckill/preheat/{activityId}
     *        条件：status=0 才允许预热
     *        操作：SET Redis stock + SET Redis activity JSON + UPDATE status=1
     *
     * 1 → 2：@Scheduled 定时任务（到达 endTime）
     *        或管理员手动操作
     *
     * 0 → 2：管理员直接下架（不设预热）
     * </pre>
     */
    private Integer status;

    /** 创建时间（数据库 DEFAULT CURRENT_TIMESTAMP） */
    private LocalDateTime createdAt;

    /** 更新时间（数据库 ON UPDATE CURRENT_TIMESTAMP） */
    private LocalDateTime updatedAt;
}
