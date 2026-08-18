-- ============================================
-- 素简商城 - 数据库初始化脚本
-- 执行前请先创建数据库：CREATE DATABASE sujian_mall DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
-- ============================================

-- 1. 会员等级配置表（静态数据，启动时幂等写入）
CREATE TABLE IF NOT EXISTS member_level_config (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    code        VARCHAR(20) NOT NULL UNIQUE COMMENT '等级码：REGULAR/SILVER/GOLD/BLACK',
    name        VARCHAR(20) NOT NULL COMMENT '等级名称',
    discount    DECIMAL(3,2) NOT NULL COMMENT '商品折扣率，如0.95表示95折',
    threshold   DECIMAL(10,2) NOT NULL COMMENT '升级所需累计消费门槛',
    sort        INT NOT NULL DEFAULT 0 COMMENT '排序，数字越小等级越低',
    created_at  DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='会员等级配置表';

-- 2. 用户表
CREATE TABLE IF NOT EXISTS sys_user (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    username        VARCHAR(50) NOT NULL UNIQUE COMMENT '用户名',
    password        VARCHAR(100) NOT NULL COMMENT 'BCrypt加密密码',
    phone           VARCHAR(20) COMMENT '手机号',
    email           VARCHAR(100) COMMENT '邮箱',
    level_code      VARCHAR(20) NOT NULL DEFAULT 'REGULAR' COMMENT '当前会员等级码，外键指向member_level_config.code',
    total_spent     DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '累计消费金额，用于等级升级判断',
    points_balance  INT NOT NULL DEFAULT 0 COMMENT '当前积分余额',
    role            VARCHAR(20) NOT NULL DEFAULT 'USER' COMMENT '角色：USER=普通用户 ADMIN=管理后台',
    status          TINYINT NOT NULL DEFAULT 1 COMMENT '0=禁用 1=正常',
    created_at      DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_level (level_code),
    INDEX idx_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户表';

-- 3. SPU（标准产品单位）
CREATE TABLE IF NOT EXISTS spu (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    name        VARCHAR(100) NOT NULL,
    category_id BIGINT,
    description TEXT,
    image       VARCHAR(255),
    status      TINYINT NOT NULL DEFAULT 1 COMMENT '0=下架 1=上架',
    created_at  DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='标准产品单位';

-- 4. SKU（库存量单位）
CREATE TABLE IF NOT EXISTS sku (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    spu_id      BIGINT NOT NULL,
    spec        VARCHAR(255) NOT NULL COMMENT '规格，如：白色/34×76cm',
    price       DECIMAL(10,2) NOT NULL COMMENT '原价',
    stock       INT NOT NULL DEFAULT 0 COMMENT '库存',
    image       VARCHAR(255),
    status      TINYINT NOT NULL DEFAULT 1 COMMENT '0=下架 1=上架',
    created_at  DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_spu (spu_id),
    INDEX idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='库存量单位';

-- 5. 订单主表
CREATE TABLE IF NOT EXISTS orders (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_no        VARCHAR(32) NOT NULL UNIQUE COMMENT '订单号',
    user_id         BIGINT NOT NULL COMMENT '用户ID',
    total_amount    DECIMAL(10,2) NOT NULL COMMENT '商品原价总额',
    discount_amount DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '会员折扣减免额',
    coupon_amount   DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '优惠券减免额',
    points_deduct   INT NOT NULL DEFAULT 0 COMMENT '抵扣积分数量',
    points_cost     DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '积分抵现金额',
    pay_amount      DECIMAL(10,2) NOT NULL COMMENT '实付金额',
    status          TINYINT NOT NULL DEFAULT 0 COMMENT '0=待付款 1=已付款 2=已发货 3=已完成 4=已取消',
    expire_time     DATETIME NOT NULL COMMENT '订单超时时间（下单时写入，now+30min）',
    paid_at         DATETIME COMMENT '支付时间',
    cancel_reason   VARCHAR(255) COMMENT '取消原因',
    created_at      DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_user_id (user_id),
    INDEX idx_status (status),
    INDEX idx_expire_time (expire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='订单主表';

-- 6. 订单明细
CREATE TABLE IF NOT EXISTS order_item (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    order_id    BIGINT NOT NULL COMMENT '订单ID',
    sku_id      BIGINT NOT NULL COMMENT 'SKU ID',
    spu_id      BIGINT NOT NULL COMMENT 'SPU ID',
    name        VARCHAR(100) NOT NULL COMMENT '商品名称快照',
    image       VARCHAR(255) COMMENT '商品图片快照',
    spec        VARCHAR(255) COMMENT '规格快照',
    price       DECIMAL(10,2) NOT NULL COMMENT '下单时单价（已应用会员折扣）',
    quantity    INT NOT NULL DEFAULT 1 COMMENT '购买数量',
    subtotal    DECIMAL(10,2) NOT NULL COMMENT '小计 = price × quantity',
    created_at  DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_order_id (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='订单明细';

-- 7. 秒杀活动表
CREATE TABLE IF NOT EXISTS seckill_activity (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    spu_id          BIGINT NOT NULL COMMENT '关联SPU',
    sku_id          BIGINT NOT NULL COMMENT '关联SKU',
    activity_name   VARCHAR(100) NOT NULL COMMENT '活动名称',
    seckill_price   DECIMAL(10,2) NOT NULL COMMENT '秒杀价',
    total_stock     INT NOT NULL COMMENT '活动总库存',
    available_stock INT NOT NULL COMMENT '剩余可抢库存',
    start_time      DATETIME NOT NULL COMMENT '活动开始时间',
    end_time        DATETIME NOT NULL COMMENT '活动结束时间',
    status          TINYINT NOT NULL DEFAULT 0 COMMENT '0=未开始 1=进行中 2=已结束',
    created_at      DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_status (status),
    INDEX idx_start_time (start_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='秒杀活动表';

-- 8. 秒杀订单表
CREATE TABLE IF NOT EXISTS seckill_order (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    activity_id     BIGINT NOT NULL COMMENT '秒杀活动ID',
    user_id         BIGINT NOT NULL COMMENT '用户ID',
    sku_id          BIGINT NOT NULL COMMENT '秒杀SKU',
    seckill_price   DECIMAL(10,2) NOT NULL COMMENT '秒杀价',
    order_id        BIGINT COMMENT '关联正式订单ID（异步下单成功后回填）',
    status          TINYINT NOT NULL DEFAULT 0 COMMENT '0=待创建订单 1=订单已创建 2=订单已取消',
    created_at      DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_activity_user (activity_id, user_id),
    INDEX idx_order_id (order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='秒杀订单表';

-- 9. 优惠券模板表
CREATE TABLE IF NOT EXISTS coupon (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    coupon_name     VARCHAR(100) NOT NULL COMMENT '优惠券名称',
    coupon_type     TINYINT NOT NULL COMMENT '1=满减券 2=折扣券 3=无门槛券',
    min_amount      DECIMAL(10,2) COMMENT '使用门槛金额（满X元可用）',
    discount        DECIMAL(10,2) COMMENT '减免金额或折扣率',
    total_count     INT NOT NULL DEFAULT 0 COMMENT '总发放量（-1表示不限）',
    flash_count     INT NOT NULL DEFAULT 0 COMMENT '限量抢券数量（0表示非限量）',
    flash_per_day   INT NOT NULL DEFAULT 0 COMMENT '每日限量数量（0表示不限）',
    valid_days      INT NOT NULL DEFAULT 7 COMMENT '领取后有效天数',
    status          TINYINT NOT NULL DEFAULT 1 COMMENT '0=停用 1=启用',
    created_at      DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='优惠券模板表';

-- 10. 用户优惠券表
CREATE TABLE IF NOT EXISTS user_coupon (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    coupon_id       BIGINT NOT NULL COMMENT '优惠券模板ID',
    user_id         BIGINT NOT NULL COMMENT '用户ID',
    coupon_no       VARCHAR(32) NOT NULL UNIQUE COMMENT '优惠券编号',
    status          TINYINT NOT NULL DEFAULT 0 COMMENT '0=未使用 1=已使用 2=已过期',
    receive_time    DATETIME NOT NULL COMMENT '领取时间',
    expire_time     DATETIME NOT NULL COMMENT '到期时间',
    used_order_id   BIGINT COMMENT '使用时的订单ID',
    used_at         DATETIME COMMENT '使用时间',
    created_at      DATETIME DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_user_status (user_id, status),
    INDEX idx_coupon_id (coupon_id),
    INDEX idx_expire_time (expire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户优惠券表';

-- 11. 积分变动记录表
CREATE TABLE IF NOT EXISTS points_record (
    id          BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id     BIGINT NOT NULL COMMENT '用户ID',
    change_type TINYINT NOT NULL COMMENT '1=获得 2=消耗',
    amount      DECIMAL(10,2) NOT NULL COMMENT '变动积分数（正数为获得，负数为消耗）',
    balance_after INT NOT NULL COMMENT '变动后余额',
    source      VARCHAR(50) NOT NULL COMMENT '来源：order_pay/points_exchange/points_deduct',
    source_id   BIGINT COMMENT '来源业务ID（如订单ID）',
    remark      VARCHAR(255) COMMENT '备注',
    created_at  DATETIME DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_user_id (user_id),
    INDEX idx_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='积分变动记录表';

-- ============================================
-- 初始化数据
-- ============================================

-- 初始化会员等级配置（幂等，重复执行不报错）
INSERT IGNORE INTO member_level_config (code, name, discount, threshold, sort) VALUES
('REGULAR', '普通会员', 1.00, 0.00, 0),
('SILVER',  '银卡会员', 0.95, 500.00, 1),
('GOLD',    '金卡会员', 0.90, 2000.00, 2),
('BLACK',   '黑卡会员', 0.85, 5000.00, 3);

-- 初始化管理员账号（密码：admin123，BCrypt哈希）
INSERT IGNORE INTO sys_user (username, password, role, level_code, points_balance, total_spent, status) VALUES
('admin', '$2a$10$N.zmdr9k7uOCQb376NoUnuTJ8iAt6Z5EHsM8lE9lBOsl7iKTVKIUi', 'ADMIN', 'REGULAR', 0, 0.00, 1);
