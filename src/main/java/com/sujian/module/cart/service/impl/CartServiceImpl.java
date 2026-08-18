package com.sujian.module.cart.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sujian.common.constant.RedisKey;
import com.sujian.common.exception.BizException;
import com.sujian.module.cart.dto.CartItemVO;
import com.sujian.module.cart.service.CartService;
import com.sujian.module.product.entity.Sku;
import com.sujian.module.product.entity.Spu;
import com.sujian.module.product.mapper.SkuMapper;
import com.sujian.module.product.mapper.SpuMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 购物车服务实现（纯 Redis Hash，无数据库表）
 *
 * <p><b>Redis Hash 结构：</b></p>
 * <pre>
 * Key:   cart:{userId}              （RedisKey.CART_PREFIX + userId）
 * Field: skuId                      （String 类型）
 * Value: CartItemVO 的 JSON 字符串   （手动 Jackson 序列化）
 *
 * 示例：
 *   HSET cart:123 "1001" '{"skuId":1001,"spuId":26,"name":"机械键盘",...}'
 * </pre>
 *
 * <p><b>为什么用 StringRedisTemplate 而不是 RedisTemplate？</b></p>
 * <pre>
 * 调研结论（见 docs/P2技术选型调研.md）：
 * 1. Hash 的 field 本身就是 String，StringRedisTemplate 天然匹配
 * 2. value 我们手动用 Jackson 序列化，类型安全在自己手里
 * 3. 没有 GenericJackson2JsonRedisSerializer 的 @class 元数据开销（省内存）
 * 4. Redis 里直接可读，调试方便：HGETALL cart:123 就是干净的 JSON
 * </pre>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CartServiceImpl implements CartService {

    private final StringRedisTemplate stringRedisTemplate;
    private final SkuMapper skuMapper;
    private final SpuMapper spuMapper;

    /** 手动 JSON 序列化器（线程安全，可复用） */
    private final ObjectMapper objectMapper;

    /** 购物车过期时间：30 天（长期不登录自动清理） */
    private static final long CART_TTL_DAYS = 30;

    /**
     * 加入购物车
     *
     * <p><b>业务规则：</b></p>
     * <ol>
     *   <li>校验 SKU 是否存在且上架</li>
     *   <li>如果购物车已有该 SKU → 数量累加</li>
     *   <li>如果没有 → 组装 CartItemVO 存入</li>
     *   <li>刷新购物车过期时间（30 天）</li>
     * </ol>
     *
     * <p><b>💡 为什么这里不校验库存？</b></p>
     * 购物车只是"暂存选择"，真正的库存校验在【下单时】做（乐观锁扣库存）。
     * 如果加购就锁库存，用户加购 10 件不付款，库存就一直被占着。
     */
    @Override
    public void add(Long userId, Long skuId, Integer quantity) {
        // 1. 校验 SKU 存在且上架
        Sku sku = skuMapper.selectById(skuId);
        if (sku == null || sku.getStatus() != 1) {
            throw new BizException("商品不存在或已下架");
        }

        String key = RedisKey.CART_PREFIX + userId;
        String field = String.valueOf(skuId);

        // 2. 读取已有条目（可能为 null）
        String existingJson = (String) stringRedisTemplate.opsForHash().get(key, field);
        CartItemVO item;
        if (existingJson != null) {
            // 已有该商品 → 数量累加（先反序列化再改数量再序列化）
            item = fromJson(existingJson);
            item.setQuantity(item.getQuantity() + quantity);
        } else {
            // 新商品 → 查询 SPU 信息组装完整条目
            item = new CartItemVO();
            item.setSkuId(skuId);
            item.setSpuId(sku.getSpuId());
            item.setPrice(sku.getPrice());
            item.setSpec(sku.getSpec());
            item.setQuantity(quantity);

            Spu spu = spuMapper.selectById(sku.getSpuId());
            if (spu != null) {
                item.setName(spu.getName());
                item.setImage(sku.getImage() != null ? sku.getImage() : spu.getImage());
            } else {
                item.setName("未知商品");
            }
        }

        // 3. 写回 Redis（field = skuId，value = JSON）
        stringRedisTemplate.opsForHash().put(key, field, toJson(item));

        // 4. 刷新过期时间（每次操作购物车都重置 30 天）
        stringRedisTemplate.expire(key, CART_TTL_DAYS, TimeUnit.DAYS);

        log.debug("用户 {} 加购成功 skuId={} quantity={}", userId, skuId, quantity);
    }

    /**
     * 修改购物车中某商品数量
     *
     * <p><b>⚠️ 如果条目不存在怎么办？</b></p>
     * 说明前端状态与 Redis 不同步（比如 Redis 过期被清），
     * 直接抛业务异常，前端刷新购物车即可恢复。
     */
    @Override
    public void updateQuantity(Long userId, Long skuId, Integer quantity) {
        if (quantity == null || quantity < 1) {
            throw new BizException("数量必须大于0");
        }

        String key = RedisKey.CART_PREFIX + userId;
        String field = String.valueOf(skuId);

        String existingJson = (String) stringRedisTemplate.opsForHash().get(key, field);
        if (existingJson == null) {
            throw new BizException("购物车中没有该商品");
        }

        CartItemVO item = fromJson(existingJson);
        item.setQuantity(quantity);
        stringRedisTemplate.opsForHash().put(key, field, toJson(item));
        stringRedisTemplate.expire(key, CART_TTL_DAYS, TimeUnit.DAYS);
    }

    /**
     * 删除购物车中某商品（HDEL）
     */
    @Override
    public void remove(Long userId, Long skuId) {
        String key = RedisKey.CART_PREFIX + userId;
        stringRedisTemplate.opsForHash().delete(key, String.valueOf(skuId));
    }

    /**
     * 获取购物车全部商品（HGETALL）
     *
     * <p><b>💡 为什么返回 List 而不是 Map？</b></p>
     * 前端展示需要的是有序的商品列表，Map 的迭代顺序不稳定。
     * 我们遍历所有 value 反序列化，组装成 List<CartItemVO> 返回。
     */
    @Override
    public List<CartItemVO> list(Long userId) {
        String key = RedisKey.CART_PREFIX + userId;
        Map<Object, Object> entries = stringRedisTemplate.opsForHash().entries(key);

        return entries.values().stream()
                .map(value -> fromJson((String) value))
                .toList();
    }

    /**
     * 清空购物车（DEL key）
     */
    @Override
    public void clear(Long userId) {
        stringRedisTemplate.delete(RedisKey.CART_PREFIX + userId);
    }

    // ==================== 内部工具方法 ====================

    /**
     * JSON → CartItemVO（反序列化）
     *
     * <p><b>⚠️ 为什么把异常包装成 BizException？</b></p>
     * 反序列化失败说明 Redis 中的数据格式异常（极端情况），
     * 属于业务错误而非程序 bug，抛 BizException 由全局异常处理器统一返回。
     */
    private CartItemVO fromJson(String json) {
        try {
            return objectMapper.readValue(json, CartItemVO.class);
        } catch (JsonProcessingException e) {
            log.error("购物车数据反序列化失败: {}", json, e);
            throw new BizException("购物车数据异常，请重新加入");
        }
    }

    /**
     * CartItemVO → JSON（序列化）
     */
    private String toJson(CartItemVO item) {
        try {
            return objectMapper.writeValueAsString(item);
        } catch (JsonProcessingException e) {
            throw new BizException("购物车数据处理失败");
        }
    }
}
