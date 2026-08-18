package com.sujian.module.member.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 会员等级配置实体
 * 对应数据库表：member_level_config
 * 静态数据，项目启动时写入，通过 CommandLineRunner 幂等初始化
 */
@Data
@TableName("member_level_config")
public class MemberLevelConfig {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 等级码：REGULAR / SILVER / GOLD / BLACK */
    private String code;

    /** 等级名称 */
    private String name;

    /** 商品折扣率（如 0.95 表示 95 折） */
    private BigDecimal discount;

    /** 升级所需累计消费门槛（元） */
    private BigDecimal threshold;

    /** 排序，数字越小等级越低 */
    private Integer sort;

    private LocalDateTime createdAt;
}
