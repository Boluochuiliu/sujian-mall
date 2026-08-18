package com.sujian.module.cart.service;

import com.sujian.module.cart.dto.CartItemVO;

import java.util.List;

/**
 * 购物车服务接口
 *
 * <p><b>为什么购物车用 Redis 而不是数据库？</b></p>
 * <pre>
 * 对比两种方案：
 *
 * 方案1：MySQL 存购物车（cart 表）
 *   优点：数据持久，跨设备同步
 *   缺点：每次加购/改数量都要写库，高并发下单场景 DB 压力大；
 *         购物车是"临时数据"，不需要持久化
 *
 * 方案2：Redis 存购物车（Hash 结构）★ 本项目采用
 *   优点：
 *     1. 快：Redis 是内存数据库，读写微秒级
 *     2. 天然适合购物车：Hash 的 field=skuId，天然按商品聚合
 *     3. 省 DB：购物车频繁读写，放 Redis 减轻 MySQL 压力
 *     4. 过期清理：Redis Key 可以设置过期时间，长期不登录自动清空
 *   缺点：Redis 宕机会丢购物车（可接受，购物车非核心资产）
 * </pre>
 *
 * <p><b>Redis Hash 结构：</b></p>
 * <pre>
 * Key:   cart:{userId}          （例如 cart:123）
 * Field: skuId                  （例如 "1001"）
 * Value: CartItemVO 的 JSON     （例如 {"skuId":1001,"spuId":100,...}）
 *
 * 为什么 Hash 而不是 String？
 *   - String 方案：cart:{userId}:{skuId} 一个 Key 存一个商品，商品多了 Key 爆炸
 *   - Hash 方案：一个 Key 存所有商品，一个字段一个 SKU，天然聚合 ✅
 * </pre>
 */
public interface CartService {

    /**
     * 加入购物车（已存在则累加数量）
     *
     * @param userId   用户 ID
     * @param skuId    SKU ID
     * @param quantity 数量
     */
    void add(Long userId, Long skuId, Integer quantity);

    /**
     * 修改购物车中某商品数量
     *
     * @param userId   用户 ID
     * @param skuId    SKU ID
     * @param quantity 新数量（必须 ≥ 1）
     */
    void updateQuantity(Long userId, Long skuId, Integer quantity);

    /**
     * 删除购物车中某商品
     *
     * @param userId 用户 ID
     * @param skuId  SKU ID
     */
    void remove(Long userId, Long skuId);

    /**
     * 获取购物车全部商品
     *
     * @param userId 用户 ID
     * @return 购物车条目列表
     */
    List<CartItemVO> list(Long userId);

    /**
     * 清空购物车
     *
     * @param userId 用户 ID
     */
    void clear(Long userId);
}
