package com.sujian.module.product.es;

import com.sujian.common.constant.MQConstants;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * 商品 ES 同步消费者（监听 es.sync.queue）
 *
 * <p><b>💡 同步链路全景：</b></p>
 * <pre>
 * 商品变更（创建/修改/删除）→ EsSyncProducer 发消息到 es.sync.queue
 *   → 本 Consumer 消费 → 按 spuId 去 MySQL 现查 → 写入/删除 ES 文档
 *
 * 为什么消费者"现查现写"而不是消息里带完整数据？
 *   消息在队列里排队期间，商品可能又被改过。
 *   消费者永远以"消费时刻"的 MySQL 数据为准 —— 保证最终一致。
 * </pre>
 *
 * <p><b>⚠️ 为什么不需要幂等控制？</b></p>
 * ES 文档的 _id 就是 spu.id，重复 UPSERT 只是覆盖写（幂等），
 * 重复 DELETE 也只是删一个不存在的文档（无副作用）。
 * 天然幂等，不需要像积分发放那样做去重。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EsSyncConsumer {

    private final EsSearchService esSearchService;

    @RabbitListener(queues = MQConstants.ES_SYNC_QUEUE)
    public void onMessage(EsSyncMessage message) {
        Long spuId = message.getSpuId();
        try {
            if (EsSyncMessage.ACTION_DELETE.equals(message.getAction())) {
                esSearchService.deleteDoc(spuId);
            } else {
                esSearchService.upsertDoc(spuId);
            }
        } catch (Exception e) {
            // ⚠️ 不抛出异常：MQ 会重投，ES 偶发抖动时重试即可；
            // 但如果是数据问题（如 SPU 不存在），重试也无意义，记录日志即可
            log.error("[ES] 同步失败 spuId={}, action={}, 原因: {}",
                    spuId, message.getAction(), e.getMessage(), e);
        }
    }
}
