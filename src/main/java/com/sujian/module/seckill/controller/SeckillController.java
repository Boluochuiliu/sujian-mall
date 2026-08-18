package com.sujian.module.seckill.controller;

import com.sujian.common.result.R;
import com.sujian.module.seckill.dto.SeckillActivityVO;
import com.sujian.module.seckill.dto.SeckillGrabVO;
import com.sujian.module.seckill.dto.SeckillOrderVO;
import com.sujian.module.seckill.service.SeckillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 秒杀模块控制器（用户端）
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本 Controller 是 P3 秒杀模块的用户端入口，所有接口路径以 /api/seckill 开头。
 *
 * 与 AdminController 的关系：
 *   - 本类：用户端接口（需登录）
 *   - AdminController：管理端接口（需 ADMIN 角色）
 *   - SecurityConfig 已配置：/api/admin/** 需要 hasRole("ADMIN")
 *
 * 为什么用户端和管理端分开两个 Controller？
 *   1. 职责分离：用户端关注"抢"，管理端关注"管"
 *   2. 权限隔离：用户端只需登录，管理端需要 ADMIN 角色
 *   3. 文档清晰：Swagger 分组更清晰（"秒杀用户端" vs "管理后台"）
 *
 * ⚠️ P3 秒杀链路完整流程（供理解各接口职责）：
 *   1. GET  /api/seckill/list      → 查询进行中活动列表（含 Redis 实时库存）
 *   2. GET  /api/seckill/{id}      → 查询单个活动详情
 *   3. POST /api/seckill/grab      → 用户抢购（限流 + Lua 原子扣库存 + 发 MQ）⚠️ 核心！
 *   4. GET  /api/seckill/my-orders → 查询我的秒杀订单记录
 * </pre>
 *
 * <p><b>⚠️ 易错点预警：</b></p>
 * <pre>
 * 1. userId 从 UserContext.get() 获取，不从请求参数传入：
 *    防止用户 A 传用户 B 的 ID 查别人的订单（越权漏洞）。
 *
 * 2. 抢购接口返回 SeckillGrabVO，不是直接返回布尔值：
 *    success=true 表示抢购成功（异步建单中），success=false 表示业务失败。
 *    前端根据 data.success 判断，而不是 HTTP 状态码（始终是 200）。
 *
 * 3. 金额字段（seckillPrice）全程 BigDecimal，禁止 double：
 *    double 有精度问题，金融计算必须用 BigDecimal + RoundingMode.HALF_UP。
 * </pre>
 */
@RestController
@RequestMapping("/api/seckill")
@RequiredArgsConstructor
@Tag(name = "秒杀用户端", description = "秒杀活动列表、抢购、我的秒杀订单")
public class SeckillController {

    private final SeckillService seckillService;

    // ==================== 用户端接口 ====================

    /**
     * 查询进行中（status=1）的秒杀活动列表
     *
     * <p><b>💡 为什么只返回 status=1 的活动？</b></p>
     * <pre>
     * 前端秒杀列表页只需要展示"可抢"的活动：
     *   - status=0（未开始）：用户看不到，避免提前泄露活动信息
     *   - status=2（已结束）：库存已清空，无展示价值
     *
     * 定时任务（endCleanup）会在 end_time 到达后自动将 status 从 1→2，
     * 所以正常情况下不会遗漏"刚好结束"的活动。
     * </pre>
     *
     * <p><b>💡 为什么返回 Redis 实时库存？</b></p>
     * <pre>
     * ⚠️ 这是一个常见坑！
     *
     * 预热后，库存扣减完全走 Redis（DECR seckill:stock:{id}），
     * DB 的 available_stock 不会实时更新。
     * 如果直接返回 DB 中的 available_stock，用户看到的永远是 total_stock（初始值），
     * 导致前端展示"还有 100 件"但实际已经售罄的假象。
     *
     * 正确做法：Service 层从 Redis 读取实时库存覆盖 availableStock。
     * </pre>
     *
     * <p><b>⚠️ 易错点（SPU 信息拼装）：</b></p>
     * <pre>
     * seckill_activity 表只存 spuId，不存 spuName/spuImage。
     * Service 层会根据 spuId 批量查出 SPU 信息并拼入 VO，
     * 这样前端可以一次性拿到所有展示信息，无需额外请求。
     * </pre>
     *
     * @return 进行中活动列表（含 spuName/spuImage 和 Redis 实时库存）
     */
    @GetMapping("/list")
    @Operation(summary = "秒杀活动列表", description = "查询所有进行中（status=1）的秒杀活动，含 SPU 信息和 Redis 实时库存")
    public R<List<SeckillActivityVO>> list() {
        // 💡 薄 Controller 原则：只做参数接收和结果封装，业务逻辑全在 Service 层
        return R.ok(seckillService.listActive());
    }

    /**
     * 查询单个秒杀活动详情
     *
     * <p><b>💡 与 list() 的区别：</b></p>
     * <pre>
     * list()：批量查询，只返回 status=1 的活动，适合列表页
     * getDetail()：单个查询，可查任意 status 的活动，适合详情页
     *
     * 例如：用户从列表页点击进入某个活动详情页时，
     * 前端用 activityId 调用此接口获取完整信息。
     * </pre>
     *
     * <p><b>⚠️ 易错点（活动不存在时的处理）：</b></p>
     * <pre>
     * 错误做法：return null
     *   → 前端拿到 null 后调用 vo.getSpuName() 抛 NullPointerException
     *
     * 正确做法：Service 层抛出 BizException，由 GlobalExceptionHandler 统一处理，
     *   返回 { code: 400, message: "活动不存在" }，前端友好提示用户。
     * </pre>
     *
     * @param activityId 秒杀活动 ID
     * @return 活动详情 VO（含 SPU 信息和 Redis 实时库存）
     */
    @GetMapping("/{activityId}")
    @Operation(summary = "秒杀活动详情", description = "根据活动 ID 查询单个秒杀活动的详细信息")
    public R<SeckillActivityVO> detail(@PathVariable Long activityId) {
        return R.ok(seckillService.getDetail(activityId));
    }

    /**
     * 用户秒杀抢购（P3 核心接口 ⚠️⚠️⚠️）
     *
     * <p><b>完整流程（⚠️ 必须背诵）：</b></p>
     * <ol>
     *   <li><b>Redisson 限流</b>：getRateLimiter("seckill:rate:"+id).trySetRate(OVERALL, 200, 1, SECONDS); tryAcquire(1)
     *       失败 → 返回 success=false, message="系统繁忙，请稍后再试"</li>
     *   <li><b>活动状态校验</b>：查活动 status=1 且在 [startTime, endTime] 时间内</li>
     *   <li><b>Lua 原子脚本</b>：
     *       <pre>
     *       KEYS[1]=seckill:stock:{id}  → 库存 key
     *       KEYS[2]=seckill:user:{id}   → 已购用户 Set key
     *       ARGV[1]=userId              → 当前用户 ID
     *       逻辑：SISMEMBER 判重 → GET/DECR 扣库存 → SADD 标记已购
     *       返回值：1=成功，0=已参与过，-1=库存不足
     *       </pre>
     *   <li><b>结果处理</b>：
     *       <ul>
     *         <li>result=1 → 发 MQ 消息(activityId,userId,skuId,seckillPrice) → 返回 success=true</li>
     *         <li>result=0 → 返回 success=false, message="您已经参与过本次秒杀"</li>
     *         <li>result=-1 → 返回 success=false, message="库存不足"</li>
     *       </ul>
     * </ol>
     *
     * <p><b>⚠️ 易错点（为什么不抛异常？）</b></p>
     * <pre>
     * 抢购失败（已参与过、库存不足）是"预期内"的业务失败，
     * 不应该抛 BizException（会让 GlobalExceptionHandler 记录 ERROR 日志）。
     *
     * 正确做法：返回 success=false + message，前端展示友好提示，
     * 后端只记录 WARN 级别日志（限流拦截时）。
     *
     * 只有"非预期异常"（如 Redis 宕机、数据库连接失败）才需要抛异常。
     * </pre>
     *
     * <p><b>⚠️ 易错点（userId 来源）：</b></p>
     * <pre>
     * userId 从 UserContext.get() 获取，不从请求参数传入：
     *   - 正确：UserContext.get() → 从 JWT Token 解析，防越权
     *   - 错误：@RequestParam Long userId → 用户 A 可以传用户 B 的 ID 代抢 ❌
     * </pre>
     *
     * <p><b>⚠️ 易错点（发 MQ 的时机）：</b></p>
     * <pre>
     * 必须在 Lua 脚本返回 1（扣库存成功）之后才能发 MQ。
     * 如果 Lua 返回 0 或 -1 时也发 MQ，会导致：
     *   - Consumer 收到无效消息，空跑建单逻辑
     *   - seckill_order 表产生脏数据（已参与过的用户又插入一条记录）
     *   - 浪费 MQ 资源和 DB 写入性能
     * </pre>
     *
     * @param activityId 秒杀活动 ID
     * @return 抢购结果（success=true 表示抢购成功，异步建单中）
     */
    @PostMapping("/grab")
    @Operation(summary = "秒杀抢购", description = "用户抢购秒杀商品（限流+Lua原子扣库存+发MQ建单）⚠️ P3 核心接口")
    public R<SeckillGrabVO> grab(@RequestParam Long activityId) {
        // 💡 薄 Controller：只透传 activityId，业务逻辑全在 Service.grab()
        // ⚠️ 注意：userId 在 Service 层从 UserContext.get() 获取，防止越权
        return R.ok(seckillService.grab(activityId));
    }

    /**
     * 查询当前用户的秒杀订单列表
     *
     * <p><b>💡 数据来源：</b></p>
     * <pre>
     * 直接查 seckill_order 表（不 JOIN orders 表），因为：
     *   1. seckill_order 本身存储了 activity_id、user_id、sku_id、seckill_price 快照
     *   2. order_id 字段关联正式订单（NULL=建单中/失败，非空=已创建）
     *   3. status 字段表示状态（0=待创建 1=已创建 2=已取消）
     *
     * 需要额外查询的字段（从 orders/spu 表拼装）：
     *   - orderNo/createTime/expireTime：来自 orders 表（通过 order_id 关联）
     *   - spuName/spuImage：来自 spu 表（通过 skuId → spuId）
     * </pre>
     *
     * <p><b>⚠️ 易错点（userId 来源）：</b></p>
     * <pre>
     * 和 grab() 接口同理，userId 从 UserContext.get() 获取，
     * 不从请求参数传入，防止用户 A 查用户 B 的订单。
     * </pre>
     *
     * <p><b>💡 前端如何使用此接口？</b></p>
     * <pre>
     * 场景1：抢购成功后立即跳转"我的秒杀订单"页面
     *   - POST /api/seckill/grab 返回 success=true
     *   - 前端 500ms 后轮询 GET /api/seckill/my-orders
     *   - 查到 status=1 + order_id 非空 → 跳转订单详情页
     *
     * 场景2：用户主动查看历史秒杀记录
     *   - 直接从"我的订单"入口进入，展示所有 status 的记录
     *   - status=0：展示"秒杀成功，创建中…"（loading 态）
     *   - status=1：展示为普通订单，可支付
     *   - status=2：展示"已取消"
     * </pre>
     *
     * @return 当前用户的秒杀订单列表
     */
    @GetMapping("/my-orders")
    @Operation(summary = "我的秒杀订单", description = "查询当前登录用户的秒杀订单记录（含订单号、商品快照、状态）")
    public R<List<SeckillOrderVO>> myOrders() {
        // 💡 userId 从 UserContext.get() 获取，防越权
        return R.ok(seckillService.myOrders());
    }
}
