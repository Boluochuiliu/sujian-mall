package com.sujian.module.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户实体类
 *
 * <p><b>对应数据库表：</b>sys_user</p>
 *
 * <p><b>为什么用 @TableName？</b></p>
 * <pre>
 * MyBatis-Plus 默认将类名转为表名：
 *   User → user 表
 *
 * 但我们的表名是 sys_user，所以需要显式指定。
 * </pre>
 *
 * <p><b>关键字段说明：</b></p>
 * <ul>
 *   <li>level_code：会员等级码，外键指向 member_level_config.code</li>
 *   <li>total_spent：累计消费金额，用于判断会员等级升级</li>
 *   <li>points_balance：当前积分余额</li>
 *   <li>role：角色，USER=普通用户，ADMIN=管理后台</li>
 * </ul>
 */
@Data                  // Lombok：自动生成 getter/setter/toString/equals/hashCode
@TableName("sys_user") // 指定对应的数据库表名
public class User {

    /**
     * 用户 ID（主键，自增）
     *
     * <p><b>为什么用 IdType.AUTO？</b></p>
     * MySQL 的 AUTO_INCREMENT 特性，插入时数据库自动分配 ID。
     * 其他选项：
     *   - ASSIGN_ID：雪花算法（分布式场景）
     *   - INPUT：手动指定 ID
     */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 用户名（唯一，用于登录） */
    private String username;

    /**
     * 密码（BCrypt 加密后的字符串）
     *
     * <p><b>⚠️ 重要：</b></p>
     * 这里存储的是加密后的密码，不是明文！
     * BCrypt 加密后的格式：$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi
     * 长度固定 60 位，所以 VARCHAR(100) 足够。
     */
    private String password;

    /** 手机号（可选） */
    private String phone;

    /** 邮箱（可选） */
    private String email;

    /**
     * 会员等级码
     *
     * <p><b>可选值：</b></p>
     * <ul>
     *   <li>REGULAR：普通会员（注册默认）</li>
     *   <li>SILVER：银卡会员（累计消费 ≥ 500 元）</li>
     *   <li>GOLD：金卡会员（累计消费 ≥ 2000 元）</li>
     *   <li>BLACK：黑卡会员（累计消费 ≥ 5000 元）</li>
     * </ul>
     */
    private String levelCode;

    /**
     * 累计消费金额
     *
     * <p><b>为什么用 BigDecimal 而不是 double？</b></p>
     * <pre>
     * double 是浮点数，存在精度问题：
     *   0.1 + 0.2 = 0.30000000000000004  ❌
     *
     * BigDecimal 是精确小数，适合金额计算：
     *   new BigDecimal("0.1").add(new BigDecimal("0.2")) = 0.3  ✅
     *
     * 金融相关字段（金额、积分）一律用 BigDecimal 或 Int，禁用 double/float。
     * </pre>
     */
    private BigDecimal totalSpent;

    /** 积分余额 */
    private Integer pointsBalance;

    /**
     * 角色
     *
     * <p><b>可选值：</b></p>
     * <ul>
     *   <li>USER：普通用户，可以下单、购物</li>
     *   <li>ADMIN：管理员，可以管理商品、秒杀活动、优惠券</li>
     * </ul>
     *
     * <p><b>⚠️ 注意：</b></p>
     * 注册接口固定设置 role="USER"，管理员账号只能通过 SQL 直接插入。
     * 防止恶意用户通过注册接口获取管理员权限。
     */
    private String role;

    /**
     * 账号状态
     *
     * <ul>
     *   <li>0：禁用（违规封号）</li>
     *   <li>1：正常</li>
     * </ul>
     */
    private Integer status;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 更新时间 */
    private LocalDateTime updatedAt;
}
