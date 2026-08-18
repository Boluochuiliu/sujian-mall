package com.sujian.module.seckill.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sujian.common.result.R;
import com.sujian.module.seckill.dto.SeckillActivityVO;
import com.sujian.module.seckill.dto.SeckillCreateRequest;
import com.sujian.module.seckill.service.SeckillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * 秒杀模块管理端控制器
 *
 * <p><b>💡 设计意图：</b></p>
 * <pre>
 * 本 Controller 是 P3 秒杀模块的管理端入口，所有接口路径以 /api/admin/seckill 开头。
 *
 * 与 SeckillController（用户端）的关系：
 *   - SeckillController：用户端接口，路径 /api/seckill，只需登录
 *   - 本类：管理端接口，路径 /api/admin/seckill，需要 ROLE_ADMIN（SecurityConfig 配置）
 *
 * 管理端职责（对应 SeckillService 接口方法）：
 *   1. POST /api/admin/seckill            → createActivity()    创建活动（status=0）
 *   2. POST /api/admin/seckill/preheat/{id} → preheat()         预热活动（status=0→1）
 *   3. GET  /api/admin/seckill/list        → adminList()        分页查询活动列表
 *   4. PATCH /api/admin/seckill/{id}/status → updateStatus()    手动修改活动状态
 *   5. DELETE /api/admin/seckill/{id}      → deleteActivity()   物理删除活动
 *
 * ⚠️ 为什么创建独立 Controller 而不是塞进 AdminController？
 *   1. 职责分离：AdminController 管商品/订单/用户，本类专管秒杀
 *   2. 依赖清晰：本类注入 SeckillService，不需要 OrderMapper/SpuMapper 等杂项
 *   3. Swagger 分组：文档更清晰，"秒杀管理" vs "通用管理"
 * </pre>
 *
 * <p><b>⚠️ 易错点预警：</b></p>
 * <pre>
 * 1. 预热接口必须在活动 status=0 时才能调用，否则返回业务错误。
 *    这不是 Controller 层的校验，而是 SeckillService.preheat() 内部校验。
 *    Controller 层只做薄封装，不重复实现业务逻辑。
 *
 * 2. 金额字段全程 BigDecimal，禁止 double：
 *    seckillPrice 前端传入的是 JSON 数字，Jackson 反序列化自动转为 BigDecimal，
 *    但 Controller 层不应做二次转换，交给 Service 层处理即可。
 *
 * 3. 分页参数 page/size 默认值从 1/20 开始：
 *    与 MyBatis-Plus Page 构造器一致（current 从 1 开始），
 *    避免前端传 0 导致分页计算错误。
 * </pre>
 */
@Slf4j
@RestController
@RequestMapping("/api/admin/seckill")
@RequiredArgsConstructor
@Tag(name = "秒杀管理端", description = "秒杀活动的创建、预热、列表查询、状态修改、删除")
public class AdminSeckillController {

    private final SeckillService seckillService;

    // ==================== 创建活动 ====================

    /**
     * 创建秒杀活动
     *
     * <p><b>💡 流程：</b></p>
     * <pre>
     * 1. 校验 spu/sku 存在且关联关系正确
     * 2. 校验时间区间合法（startTime < endTime，startTime > now）
     * 3. 校验秒杀价 < 原价
     * 4. 校验 totalStock <= sku.stock
     * 5. 插入 seckill_activity（availableStock=totalStock, status=0）
     * 6. 返回 SeckillActivityVO（含 spuName/spuImage）
     * </pre>
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 1. 不要在 Controller 层做业务校验！
     *    例如：不要在这里判断"秒杀价是否低于原价"，应该在 Service 层校验。
     *    Controller 层只负责接收请求参数和封装响应，业务逻辑全在 Service 层。
     *
     * 2. DTO 上加了 @Valid 注解，但本项目未引入 javax.validation 依赖，
     *    所以不使用 @Valid 触发校验，改由 Service 层手动校验所有入参。
     * </pre>
     *
     * @param request 创建活动请求体
     * @return 创建成功返回活动详情 VO（含 spuName/spuImage）
     */
    @PostMapping
    @Operation(summary = "创建秒杀活动", description = "创建活动（status=0），需校验SPU/SKU存在、价格/时间/库存合法性")
    public R<SeckillActivityVO> create(@RequestBody SeckillCreateRequest request) {
        // 💡 薄 Controller 原则：只透传 request，业务逻辑全在 Service.createActivity()
        log.info("[秒杀管理] 收到创建活动请求 spuId={}, skuId={}, price={}",
                request.getSpuId(), request.getSkuId(), request.getSeckillPrice());
        return R.ok(seckillService.createActivity(request));
    }

    // ==================== 预热活动 ====================

    /**
     * 预热秒杀活动（⚠️ P3 核心操作）
     *
     * <p><b>💡 预热的作用：</b></p>
     * <pre>
     * 创建活动后 status=0（未开始），用户无法抢购。
     * 预热是"激活"开关：
     *   1. Redis SET seckill:stock:{id} = availableStock（写入初始库存）
     *   2. Redis SET seckill:activity:{id} = 活动JSON（供抢购时快速读取）
     *   3. DB UPDATE status=1 WHERE id=? AND status=0（乐观锁防重复预热）
     *
     * 为什么单独一个接口而不合并到 createActivity？
     *   管理端可能在活动开始前很久就创建好活动，预热是"上线"动作，
     *   与"创建"解耦，方便管理员控制活动上线时机。
     * </pre>
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 1. 只有 status=0 的活动才允许预热：
     *    - status=1（进行中）→ 已预热，无需重复预热
     *    - status=2（已结束）→ 不可预热
     *    这个校验在 Service 层完成，Controller 层不重复实现。
     *
     * 2. 乐观锁防止重复预热：
     *    SQL: UPDATE seckill_activity SET status=1 WHERE id=? AND status=0
     *    如果并发预热，只有一个请求能成功（影响行数=1），其他返回 0。
     * </pre>
     *
     * @param activityId 活动 ID
     * @return 预热成功返回 success，失败抛出 BizException（由全局异常处理器统一处理）
     */
    @PostMapping("/preheat/{activityId}")
    @Operation(summary = "预热秒杀活动", description = "将 status=0 的活动预热为 status=1，写入Redis库存和JSON")
    public R<Void> preheat(@PathVariable Long activityId) {
        // 💡 薄 Controller：直接透传 activityId，业务逻辑全在 Service.preheat()
        log.info("[秒杀管理] 收到预热请求 activityId={}", activityId);
        seckillService.preheat(activityId);
        return R.ok();
    }

    // ==================== 分页列表查询 ====================

    /**
     * 管理端分页查询秒杀活动列表
     *
     * <p><b>💡 与普通列表的区别：</b></p>
     * <pre>
     * 用户端列表（GET /api/seckill/list）：
     *   - 只返回 status=1（进行中）的活动
     *   - 不含分页参数
     *
     * 管理端列表（GET /api/admin/seckill/list）：
     *   - 支持按 status 筛选（null=全部，0/1/2=指定状态）
     *   - 支持分页（page + size）
     *   - 用于管理后台展示所有活动的统计信息
     * </pre>
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 1. 分页参数 page 从 1 开始（不是 0），与 MyBatis-Plus Page 构造器约定一致。
     *    如果前端传 page=0，MyBatis-Plus 会返回第 0 页（空数据）。
     *    用 @RequestParam(defaultValue = "1") 兜底。
     *
     * 2. status 参数为 null 时查询全部状态，不为 null 时按状态筛选。
     *    这个逻辑在 Service.adminList() 中通过动态 SQL（<if> 标签）实现。
     * </pre>
     *
     * @param page  页码（从 1 开始，默认 1）
     * @param size  每页条数（默认 20）
     * @param status 活动状态筛选（null=全部，0=未开始，1=进行中，2=已结束）
     * @return 分页结果 { list: [...], total: N }
     */
    @GetMapping("/list")
    @Operation(summary = "秒杀活动分页列表", description = "管理端分页查询秒杀活动，支持按状态筛选")
    public R<?> list(
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "20") Long size,
            @RequestParam(required = false) Integer status) {
        // 💡 薄 Controller：只透传分页参数，Service 层处理查询和 VO 拼装
        IPage<SeckillActivityVO> result = seckillService.adminList(page.intValue(), size.intValue(), status);
        // 返回 { list, total } 结构，与前端分页组件约定一致
        return R.ok(new java.util.HashMap<String, Object>() {{
            put("list", result.getRecords());
            put("total", result.getTotal());
        }});
    }

    // ==================== 修改活动状态 ====================

    /**
     * 管理员手动修改活动状态
     *
     * <p><b>💡 使用场景：</b></p>
     * <pre>
     * 场景1：活动进行中，发现异常（如价格设置错误），管理员手动下架：
     *   PATCH /api/admin/seckill/{id}/status { "status": 2 }
     *
     * 场景2：活动未开始，想提前结束（如商品突然缺货）：
     *   PATCH /api/admin/seckill/{id}/status { "status": 2 }
     *
     * 场景3：活动已结束，但 Redis 数据未清理，管理员手动重置：
     *   PATCH /api/admin/seckill/{id}/status { "status": 0 }
     * </pre>
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 1. 修改状态时必须同步清理 Redis Key：
     *    - DEL seckill:stock:{id}（库存 key）
     *    - DEL seckill:user:{id}（已购用户集合）
     *    - DEL seckill:activity:{id}（活动 JSON）
     *    不清理的后果：用户仍能从 Redis 抢到库存（DB 已改状态但 Redis 还有数据）❌
     *
     * 2. 清理顺序：先清 Redis，再更新 DB（防止并发窗口期用户还能抢到）
     *    这个逻辑在 Service.updateStatus() 中实现。
     *
     * 3. 管理端是低频操作，不做乐观锁校验（与预热接口的乐观锁不同）。
     * </pre>
     *
     * @param activityId 活动 ID
     * @param body       { "status": 0|1|2 }
     * @return 修改成功返回 success
     */
    @PatchMapping("/{activityId}/status")
    @Operation(summary = "修改活动状态", description = "管理员手动修改秒杀活动状态，同步清理Redis缓存")
    public R<Void> updateStatus(@PathVariable Long activityId, @RequestBody java.util.Map<String, Integer> body) {
        Integer status = body.get("status");
        if (status == null) {
            return R.fail("状态值不能为空");
        }
        // 💡 薄 Controller：透传 activityId 和 status，Service 层处理 Redis 清理 + DB 更新
        log.info("[秒杀管理] 收到状态更新请求 activityId={} status={}", activityId, status);
        seckillService.updateStatus(activityId, status);
        return R.ok();
    }

    // ==================== 删除活动 ====================

    /**
     * 管理端删除秒杀活动（物理删除）
     *
     * <p><b>⚠️ 易错点：</b></p>
     * <pre>
     * 1. 不能删除 status=1（进行中）的活动：
     *    - 用户可能正在抢购，删除后建单会找不到活动 → 异常
     *    - 已抢购的用户看到"活动不存在" → 体验极差
     *    正确做法：只允许删除 status=0（未开始）或 status=2（已结束）的活动。
     *
     * 2. 删除时必须同步清理 Redis Key：
     *    - DEL seckill:stock:{id}
     *    - DEL seckill:user:{id}
     *    - DEL seckill:activity:{id}
     *    不清理的后果：DB 已删除但 Redis 还有数据 → 僵尸 Key + 用户仍能抢购 ❌
     *
     * 3. 删除顺序：先删 Redis，再删 DB（防并发窗口期）
     *    这个逻辑在 Service.deleteActivity() 中实现。
     * </pre>
     *
     * @param activityId 活动 ID
     * @return 删除成功返回 success
     */
    @DeleteMapping("/{activityId}")
    @Operation(summary = "删除秒杀活动", description = "物理删除活动（status=1的活动不允许删除），同步清理Redis缓存")
    public R<Void> delete(@PathVariable Long activityId) {
        // 💡 薄 Controller：透传 activityId，Service 层处理前置校验 + Redis 清理 + DB 删除
        log.info("[秒杀管理] 收到删除活动请求 activityId={}", activityId);
        seckillService.deleteActivity(activityId);
        return R.ok();
    }
}
