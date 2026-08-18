package com.sujian.module.product.es;

import com.sujian.module.order.mq.RabbitMQExchangeAndKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * 商品 ES 同步消息生产者
 *
 * <p><b>💡 为什么商品变更要走 MQ 而不是直接写 ES？</b></p>
 * <pre>
 * 商品变更（新增/改价/上下架）时，如果直接在请求线程里写 ES：
 *   1. 增加了请求响应时间（ES 写入是额外一次网络 IO）
 *   2. ES 抖动会拖垮商品接口（ES 挂了 → 商品也创建不了 ❌）
 *   3. 高并发写入 ES 会形成新的瓶颈
 *
 * 走 MQ 异步同步：
 *   请求线程只写 MySQL（快），变更消息进 es.sync.queue，
 *   消费者慢慢同步到 ES —— 削峰 + 解耦 + 故障隔离
 * </pre>
 *
 * <p><b>⚠️ 为什么"先写 MySQL，再发 MQ"的顺序很重要？</b></p>
 * 本项目在 Service 里先写 MySQL（事务提交后），再发 MQ。
 * 如果先发 MQ，消费者可能比 MySQL 事务先执行 —— 查到旧数据/查不到数据。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EsSyncProducer {

    private final RabbitTemplate rabbitTemplate;

    /**
     * 发送"新增/更新"同步消息（商品创建、修改、上下架时调用）
     *
     * @param spuId 商品 SPU ID
     */
    public void sendUpsert(Long spuId) {
        send(spuId, EsSyncMessage.ACTION_UPSERT);
    }

    /**
     * 发送"删除"同步消息（商品删除时调用）
     *
     * @param spuId 商品 SPU ID
     */
    public void sendDelete(Long spuId) {
        send(spuId, EsSyncMessage.ACTION_DELETE);
    }

    private void send(Long spuId, String action) {
        rabbitTemplate.convertAndSend(
                RabbitMQExchangeAndKey.EXCHANGE,
                "es.sync",                      // 路由键 → 绑定 es.sync.queue
                new EsSyncMessage(spuId, action)
        );
        log.info("[ES同步] 已发送消息 spuId={}, action={}", spuId, action);
    }
}
