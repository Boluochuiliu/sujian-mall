package com.sujian.module.points.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 积分流水记录实体
 *
 * <p><b>对应数据库表：</b>points_record</p>
 *
 * <p><b>💡 为什么积分变动要"记流水账"？</b></p>
 * <pre>
 * 积分余额存在 sys_user.points_balance（快照值），
 * 但光有余额不够——需要知道"每一分钱怎么来的、怎么走的"：
 *   1. 审计：用户投诉"我积分怎么少了？" → 查流水即可还原
 *   2. 幂等：通过 source + source_id 判断某笔积分是否已发/已回扣
 *   3. 对账：余额 = Σ(所有流水) 可以对账校验
 *
 * 这就是"流水表 + 余额快照"的双写模式（类似银行账户）。
 * </pre>
 *
 * <p><b>change_type 语义：</b></p>
 * <ul>
 *   <li>1 = 获得（积分增加）</li>
 *   <li>2 = 消耗（积分减少）</li>
 * </ul>
 *
 * <p><b>source（来源）枚举：</b></p>
 * <ul>
 *   <li>order_pay           — 订单支付返积分</li>
 *   <li>order_deduct        — 订单创建时积分抵现</li>
 *   <li>order_cancel        — 已付款订单取消，回扣积分</li>
 *   <li>order_cancel_refund — 订单取消，返还抵现积分</li>
 *   <li>points_exchange     — 积分兑换优惠券</li>
 * </ul>
 */
@Data
@TableName("points_record")
public class PointsRecord {

    /** 积分抵现换算：100 积分 = 1 元 */
    public static final BigDecimal POINTS_DEDUCT_DIVISOR = new BigDecimal("100");

    /** 积分抵现上限比例：最多抵订单金额的 20% */
    public static final BigDecimal POINTS_DEDUCT_MAX_RATIO = new BigDecimal("0.20");

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户 ID */
    private Long userId;

    /** 变动类型：1=获得 2=消耗 */
    private Integer changeType;

    /** 变动积分数（正数=获得，负数=消耗） */
    private BigDecimal amount;

    /** 变动后余额快照 */
    private Integer balanceAfter;

    /** 来源：order_pay / order_deduct / order_cancel / order_cancel_refund / points_exchange */
    private String source;

    /** 来源业务 ID（如订单 ID、优惠券模板 ID） */
    private Long sourceId;

    /** 备注 */
    private String remark;

    private LocalDateTime createdAt;
}
