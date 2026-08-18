package com.sujian.module.product.controller;

import com.sujian.common.annotation.RateLimit;
import com.sujian.common.result.R;
import com.sujian.module.product.dto.SpuCreateRequest;
import com.sujian.module.product.dto.SpuDetailVO;
import com.sujian.module.product.dto.SpuPageVO;
import com.sujian.module.product.es.EsSearchService;
import com.sujian.module.product.service.ProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

/**
 * 商品控制器
 *
 * <p><b>接口说明：</b></p>
 * <table border="1">
 *   <tr><th>接口</th><th>方法</th><th>说明</th></tr>
 *   <tr><td>POST /api/admin/product/spu</td><td>创建</td><td>管理后台，需要 ADMIN 角色</td></tr>
 *   <tr><td>GET /api/product/spu/list</td><td>分页查询</td><td>所有用户可访问</td></tr>
 *   <tr><td>GET /api/product/spu/{id}</td><td>详情</td><td>所有用户可访问</td></tr>
 * </table>
 *
 * <p><b>权限控制：</b></p>
 * - 管理后台接口（/api/admin/**）需要 ROLE_ADMIN
 * - 普通接口（/api/product/**）需要登录认证
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Tag(name = "商品管理", description = "SPU/SKU 管理接口")
public class ProductController {

    private final ProductService productService;
    private final EsSearchService esSearchService;   // P6：ES 搜索服务

    /**
     * 创建商品
     *
     * <p><b>权限：</b>需要 ADMIN 角色</p>
     *
     * @param request 创建请求（包含 SPU 信息和 SKU 列表）
     * @return 创建的 SPU ID
     */
    @PostMapping("/admin/product/spu")
    @Operation(summary = "创建商品", description = "管理后台，同时创建 SPU 和关联的 SKU")
    public R<Long> createSpu(@RequestBody SpuCreateRequest request) {
        return R.ok(productService.createSpu(request));
    }

    /**
     * 分页查询 SPU 列表
     *
     * <p><b>默认条件：</b></p>
     * - status = 1（只返回上架商品）
     * - 默认 page=1, size=10
     *
     * @param page       页码（从 1 开始）
     * @param size       每页条数
     * @param name       商品名称（可选，模糊搜索）
     * @param categoryId 类目 ID（可选）
     * @return 分页结果
     */
    @GetMapping("/product/spu/list")
    @Operation(summary = "商品列表", description = "分页查询上架商品列表")
    public R<SpuPageVO> getSpuList(
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "10") Long size,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) Long categoryId) {
        return R.ok(productService.getSpuList(page, size, name, categoryId));
    }

    /**
     * 查询 SPU 详情
     *
     * @param id SPU ID
     * @return SPU 详情（含 SKU 列表）
     */
    @GetMapping("/product/spu/{id}")
    @Operation(summary = "商品详情", description = "根据 ID 查询商品详情，包含所有 SKU")
    public R<SpuDetailVO> getSpuDetail(@PathVariable Long id) {
        return R.ok(productService.getSpuDetail(id));
    }

    /**
     * 逻辑删除商品（上下架用 updateSpu 实现，此接口用于彻底删除）
     *
     * <p><b>权限：</b>需要 ADMIN 角色</p>
     *
     * <p><b>⚠️ 为什么是逻辑删除而不是物理删除？</b></p>
     * <pre>
     * 物理删除（DELETE FROM）：历史订单引用该商品时会数据断裂
     * 逻辑删除（UPDATE status=0）：历史数据保持完整，只是对前端不可见
     * </pre>
     *
     * <p><b>MyBatis-Plus @TableLogic 机制：</b></p>
     * <pre>
     * Spu.status 字段加了 @TableLogic(value="1", delval="0")
     * 调用 deleteById(id) 时，MyBatis-Plus 自动执行：
     *   UPDATE spu SET status = 0 WHERE id = ? AND status = 1
     * 而不是 DELETE FROM spu WHERE id = ?
     * </pre>
     *
     * @param id SPU ID
     * @return 成功响应
     */
    @DeleteMapping("/admin/product/spu/{id}")
    @Operation(summary = "删除商品", description = "逻辑删除商品（status置为0），管理后台接口")
    public R<Void> deleteSpu(@PathVariable Long id) {
        productService.deleteSpu(id);
        return R.ok();
    }

    /**
     * 更新商品信息（上下架、改价、改名等）
     *
     * <p><b>权限：</b>需要 ADMIN 角色</p>
     *
     * <p><b>支持的更新操作：</b></p>
     * <ul>
     *   <li>上下架：通过 request.status 字段控制（0=下架，1=上架）</li>
     *   <li>改价：通过 skus[] 中每个 SKU 的 price 字段控制</li>
     *   <li>改规格/库存：通过 skus[] 中每个 SKU 的 spec/stock 字段控制</li>
     * </ul>
     *
     * @param id      SPU ID
     * @param request 更新内容（只需传入要修改的字段）
     * @return 成功响应
     */
    @PutMapping("/admin/product/spu/{id}")
    @Operation(summary = "更新商品", description = "更新 SPU 基本信息及关联 SKU，管理后台接口")
    public R<Void> updateSpu(@PathVariable Long id, @RequestBody SpuCreateRequest request) {
        productService.updateSpu(id, request);
        return R.ok();
    }

    /**
     * 商品搜索（P6：Elasticsearch 全文检索）
     *
     * <p><b>与 GET /product/spu/list 的区别：</b></p>
     * <pre>
     *   list   ：MySQL LIKE 模糊查询（精确子串匹配，性能差，不支持分词）
     *   search ：ES IK 分词全文检索（"高并发商城"能搜出"并发"，毫秒级）
     * </pre>
     *
     * @param keyword    搜索关键词（可空，空则返回全部上架商品）
     * @param categoryId 类目过滤（可空）
     * @param minPrice   最低价过滤（可空）
     * @param maxPrice   最高价过滤（可空）
     * @param sort       排序：price_asc / price_desc / sales_desc / newest（可空，默认相关度）
     * @param page       页码（从 1 开始）
     * @param size       每页条数
     * @return 分页搜索结果（命中关键词的 name 带 &lt;em&gt; 高亮）
     */
    @GetMapping("/product/search")
    @Operation(summary = "商品搜索", description = "ES 全文检索：IK 分词 + 多条件过滤 + 排序 + 高亮")
    @RateLimit(key = "product:search", qps = 100)   // P7：全局限流（QPS 100，超限抛"请求过于频繁"）
    public R<SpuPageVO> search(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) BigDecimal minPrice,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "1") Long page,
            @RequestParam(defaultValue = "10") Long size) {
        return R.ok(esSearchService.search(keyword, categoryId, minPrice, maxPrice, sort, page, size));
    }

    /**
     * 全量重建 ES 索引（管理后台）
     *
     * <p><b>💡 什么时候需要手动触发？</b></p>
     * <pre>
     * 1. 第一次部署：MySQL 已有数据，需要一次性灌入 ES
     * 2. 对账兜底：怀疑 ES 与 MySQL 不一致时，以 MySQL 为准全量重灌
     * 3. 索引结构变更：改了 @Document/@Field 注解后重建
     * </pre>
     *
     * @return 重建的商品文档数量
     */
    @PostMapping("/admin/product/es/rebuild")
    @Operation(summary = "全量重建ES索引", description = "以 MySQL 为准，把所有上架商品重新同步到 ES")
    public R<Integer> rebuildEsIndex() {
        return R.ok(esSearchService.rebuildAll());
    }
}
