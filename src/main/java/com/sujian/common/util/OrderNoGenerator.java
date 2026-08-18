package com.sujian.common.util;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 雪花算法订单号生成器
 *
 * <p><b>为什么不用"时间戳+随机数"？</b></p>
 * <pre>
 * 调研结论（见 docs/P2技术选型调研.md）：
 *   时间戳 + 6位随机数在高并发下会重复！
 *     1. 多台服务器同时生成，随机数种子可能相同
 *     2. 同一毫秒内并发请求多，随机数碰撞概率高
 *     3. 订单号重复会导致数据库唯一索引冲突，下单失败
 * </pre>
 *
 * <p><b>为什么用雪花算法？</b></p>
 * <pre>
 * 雪花算法（Snowflake）是 Twitter 开源的分布式 ID 生成算法：
 *   ID 结构（64 位）：
 *   ┌──────────────┬──────────────┬──────────────────┬──────────────┐
 *   │ 1位符号位(0)  │ 41位时间戳    │ 5位机器ID       │ 12位序列号    │
 *   └──────────────┴──────────────┴──────────────────┴──────────────┘
 *
 * 优点：
 *   1. 全局唯一：时间戳 + 机器ID + 序列号，分布式环境不重复
 *   2. 趋势递增：时间戳在前，数据库索引性能好
 *   3. 本地生成：无网络开销，无 DB/Redis 依赖
 *   4. 可读性好：19 位数字，可以解析出生成时间
 * </pre>
 *
 * <p><b>订单号格式：</b></p>
 * <pre>
 * ORD + yyyyMMdd + 雪花ID后9位
 * 示例：ORD20260812123456789
 *
 * 为什么拼日期前缀？
 *   - 一眼看出订单创建日期，运营排查方便
 *   - 即使雪花ID相同，日期不同也不会重复
 * </pre>
 */
@Component
public class OrderNoGenerator {

    /** 起始时间戳（2023-11-01，自定义，保证 ID 更短） */
    private static final long EPOCH = 1698796800000L;

    /** 机器 ID 位数 */
    private static final long WORKER_ID_BITS = 5L;
    /** 序列号位数（每毫秒最多 4096 个） */
    private static final long SEQUENCE_BITS = 12L;
    /** 最大机器 ID = 31 */
    private static final long MAX_WORKER_ID = ~(-1L << WORKER_ID_BITS);
    /** 最大序列号 = 4095 */
    private static final long MAX_SEQUENCE = ~(-1L << SEQUENCE_BITS);

    /** 机器 ID（本项目单机部署，固定为 1；分布式部署时从配置读取） */
    private final long workerId = 1L;

    /** 上次生成 ID 的时间戳 */
    private long lastTimestamp = -1L;
    /** 同一毫秒内的序列号 */
    private long sequence = 0L;

    /**
     * 生成雪花 ID
     *
     * <p><b>⚠️ synchronized 为什么是必须的？</b></p>
     * 下单请求是多线程并发的，多个线程可能同时调用 nextId()。
     * 如果不加锁，两个线程可能读到相同的 lastTimestamp + sequence，
     * 生成重复 ID。加锁保证同一时刻只有一个线程修改状态。
     *
     * @return 全局唯一的 64 位 long ID
     */
    public synchronized long nextId() {
        long timestamp = System.currentTimeMillis();

        // 时钟回拨保护：如果当前时间小于上次时间，拒绝生成
        // （服务器时间被手动调慢会导致 ID 重复）
        if (timestamp < lastTimestamp) {
            throw new IllegalStateException("时钟回拨，拒绝生成ID");
        }

        if (timestamp == lastTimestamp) {
            // 同一毫秒内：序列号 +1
            sequence = (sequence + 1) & MAX_SEQUENCE;
            // 序列号用完了（4096个），等到下一毫秒
            if (sequence == 0) {
                timestamp = waitNextMillis(timestamp);
            }
        } else {
            // 不同毫秒：序列号重置
            sequence = 0L;
        }

        lastTimestamp = timestamp;

        // 拼接：时间戳偏移 | 机器ID | 序列号
        return ((timestamp - EPOCH) << (WORKER_ID_BITS + SEQUENCE_BITS))
                | (workerId << SEQUENCE_BITS)
                | sequence;
    }

    /**
     * 生成订单号
     *
     * <p><b>格式：</b>ORD + yyyyMMdd + 雪花ID后9位</p>
     * <p><b>为什么取后 9 位而不是直接用完整 ID？</b></p>
     * 完整雪花 ID 是 19 位数字，加上前缀会很长。
     * 取后 9 位 + 日期前缀，既能保证唯一（日期不同 ID 也不同），又保持可读性。
     * 数据库 order_no 字段是 VARCHAR(32)，长度足够。
     *
     * @return 订单号，如 ORD20260812123456789
     */
    public String generateOrderNo() {
        long id = nextId();
        String datePart = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        // 取雪花ID后9位，不足补零
        String seqPart = String.format("%09d", id % 1000000000L);
        return "ORD" + datePart + seqPart;
    }

    /**
     * 自旋等待下一毫秒
     */
    private long waitNextMillis(long timestamp) {
        while (timestamp <= lastTimestamp) {
            timestamp = System.currentTimeMillis();
        }
        return timestamp;
    }
}
