package com.sujian.module.product.service;

import com.sujian.module.product.dto.SpuCreateRequest;
import com.sujian.module.product.dto.SpuDetailVO;
import com.sujian.module.product.dto.SpuPageVO;

/**
 * 商品服务接口
 *
 * <p><b>P1 阶段需要实现的方法：</b></p>
 * <ol>
 *   <li>createSpu() - 创建 SPU + 批量创建 SKU</li>
 *   <li>updateSpu() - 更新 SPU 信息（上下架、改价等）</li>
 *   <li>deleteSpu() - 逻辑删除（status=0）</li>
 *   <li>getSpuList() - 分页查询 SPU 列表</li>
 *   <li>getSpuDetail() - 查询 SPU 详情（含 SKU 列表）</li>
 * </ol>
 */
public interface ProductService {

    /**
     * 创建商品（SPU + SKU）
     *
     * <p><b>业务逻辑：</b></p>
     * <ol>
     *   <li>插入 SPU 记录</li>
     *   <li>批量插入 SKU 记录（关联 spu_id）</li>
     * </ol>
     *
     * <p><b>⚠️ 需要注意：</b></p>
     * 如果 SKU 列表为空，应该抛出异常。
     *
     * @param request 创建请求
     * @return 创建的 SPU ID
     */
    Long createSpu(SpuCreateRequest request);

    /**
     * 更新商品（上下架、改价等）
     *
     * <p><b>业务逻辑：</b></p>
     * <ol>
     *   <li>更新 SPU 基本信息（名称、描述、图片等）</li>
     *   <li>如果需要改价，更新对应 SKU 的价格</li>
     *   <li>如果需要上下架，更新 SPU 和所有 SKU 的状态</li>
     * </ol>
     *
     * @param id    SPU ID
     * @param request 更新请求
     */
    void updateSpu(Long id, SpuCreateRequest request);

    /**
     * 逻辑删除商品
     *
     * <p><b>⚠️ 为什么是逻辑删除而不是物理删除？</b></p>
     * <pre>
     * 物理删除：DELETE FROM spu WHERE id = ?
     *   问题：历史订单中可能引用了这个 SPU，删除后数据不一致
     *
     * 逻辑删除：UPDATE spu SET status = 0 WHERE id = ?
     *   优点：保留数据，方便追溯历史订单
     *   缺点：查询时需要加 status = 1 条件
     * </pre>
     *
     * <p><b>MyBatis-Plus 自带逻辑删除：</b></p>
     * 在 application.yml 配置了 logic-delete-field: deleted，
     * 调用 deleteById() 时会自动执行 UPDATE 而不是 DELETE。
     *
     * @param id SPU ID
     */
    void deleteSpu(Long id);

    /**
     * 分页查询 SPU 列表
     *
     * <p><b>查询条件：</b></p>
     * <ul>
     *   <li>默认只返回 status = 1（上架）的商品</li>
     *   <li>支持按名称模糊搜索</li>
     *   <li>支持按类目筛选</li>
     * </ul>
     *
     * <p><b>⚠️ 分页插件配置：</b></p>
     * MyBatis-Plus 分页需要配置 PaginationInnerInterceptor，
     * 否则分页不生效（会返回全量数据）。
     *
     * @param page   页码（从 1 开始）
     * @param size   每页条数
     * @param name   商品名称（可选，模糊搜索）
     * @param categoryId 类目 ID（可选）
     * @return 分页结果
     */
    SpuPageVO getSpuList(Long page, Long size, String name, Long categoryId);

    /**
     * 查询 SPU 详情（含 SKU 列表）
     *
     * <p><b>查询逻辑：</b></p>
     * <ol>
     *   <li>根据 id 查询 SPU</li>
     *   <li>根据 spuId 查询所有 SKU</li>
     *   <li>组装 SpuDetailVO 返回</li>
     * </ol>
     *
     * @param id SPU ID
     * @return SPU 详情（含 SKU 列表）
     */
    SpuDetailVO getSpuDetail(Long id);
}
