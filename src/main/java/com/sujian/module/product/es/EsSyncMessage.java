package com.sujian.module.product.es;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 商品 ES 同步消息（MQ 消息体）
 *
 * <p><b>💡 消息体为什么要小？</b></p>
 * 消息体只带 spuId 和 action，不带商品完整信息。
 * 消费者拿到 spuId 后去 MySQL 现查现组装 —— 保证 ES 里的一定是最新数据，
 * 避免"发消息时数据 vs 落库时数据不一致"（消息在队列里排队时商品可能又被改了）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EsSyncMessage {

    /** 操作类型常量 */
    public static final String ACTION_UPSERT = "UPSERT";
    public static final String ACTION_DELETE = "DELETE";

    /** 商品 SPU ID */
    private Long spuId;

    /** 操作类型：UPSERT（新增/更新） / DELETE（删除） */
    private String action;
}
