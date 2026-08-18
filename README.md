# 素简商城 · 高并发后端架构实战

> 一个面向学习者的电商后端项目，从 CRUD 小白一路演进到具备真实电商系统的高并发架构能力。

[![Java](https://img.shields.io/badge/Java-21-blue.svg)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5-green.svg)](https://spring.io/projects/spring-boot)
[![License](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

---

## 📖 项目简介

素简商城是一个**教学型电商系统**，通过 8 个阶段（P0-P7）渐进式实现一个完整的高并发电商后端：

| 阶段 | 模块 | 核心技术 |
|------|------|---------|
| **P0** | 用户认证 | JWT + ThreadLocal + Spring Security |
| **P1** | 商品 + 会员 | BigDecimal + 逻辑删除 + MyBatis-Plus 分页 |
| **P2** | 购物车 + 订单 | 事务 + 乐观锁 + MQ 延迟队列 |
| **P3** | 秒杀 | Lua 原子脚本 + Redisson 限流 + MQ 异步建单 |
| **P4** | 抢券 | 复用秒杀架构 + 场次隔离 |
| **P5** | 积分体系 | MQ 幂等 + 原子 setSql + Redis 缓存 |
| **P6** | ES 搜索 | 倒排索引 + IK 分词 + MQ 增量同步 |
| **P7** | 缓存防护 | 布隆过滤器 + Caffeine + SETNX 互斥锁 |

---

## 🛠️ 技术栈

```
Java 21
├── Spring Boot 3.5
├── MyBatis-Plus 3.5（ORM）
├── Spring Security（认证授权）
├── JWT（无状态认证）
│
数据库
├── MySQL 8.0
├── Redis 7.x（缓存 + 分布式锁）
├── RabbitMQ 3.x（消息队列）
└── Elasticsearch 8.x（全文搜索）
│
工具
├── Redisson（分布式限流）
├── Caffeine（本地缓存）
├── Guava（布隆过滤器）
└── Lombok（简化代码）
```

---

## 🚀 快速开始

### 环境要求

- JDK 21+
- MySQL 8.0+
- Redis 7.x
- RabbitMQ 3.x（可选，部分模块需要）
- Elasticsearch 8.x（可选，P6 需要）

### 一键启动（推荐）

```bash
# 1. 克隆项目
git clone https://github.com/yourusername/sujian-mall-backend.git
cd sujian-mall-backend

# 2. 创建数据库
mysql -u root -p -e "CREATE DATABASE sujian_mall DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

# 3. 导入初始化脚本
mysql -u root -p sujian_mall < src/main/resources/db/init.sql

# 4. 修改配置（application.yml）
#    确保 MySQL/Redis/RabbitMQ 地址正确

# 5. 启动项目
mvn spring-boot:run
```

访问 Swagger 文档：http://localhost:8080/swagger-ui.html

---

## 📁 项目结构

```
sujian-mall-backend/
├── src/main/java/com/sujian/
│   ├── SujianApplication.java          # 启动类
│   │
│   ├── common/                         # 公共组件
│   │   ├── result/R.java              # 统一响应
│   │   ├── exception/                  # 异常处理
│   │   ├── util/                       # 工具类
│   │   │   ├── JwtUtil.java           # JWT 工具
│   │   │   └── UserContext.java       # ThreadLocal 用户上下文
│   │   ├── constant/                   # 常量定义
│   │   └── annotation/                 # 自定义注解（@RateLimit）
│   │
│   ├── config/                         # 配置类
│   │   ├── SecurityConfig.java        # Spring Security
│   │   ├── MyBatisPlusConfig.java     # MyBatis-Plus 插件
│   │   ├── RedisConfig.java           # Redis 配置
│   │   ├── RabbitMQConfig.java        # MQ 配置
│   │   └── BloomFilterConfig.java     # 布隆过滤器
│   │
│   ├── auth/                           # 认证相关
│   │   └── filter/JwtAuthenticationFilter.java
│   │
│   └── module/                         # 业务模块
│       ├── user/                       # P0：用户认证
│       ├── member/                     # P1：会员等级
│       ├── product/                    # P1/P6：商品 + ES
│       ├── cart/                       # P2：购物车
│       ├── order/                      # P2：订单
│       ├── seckill/                    # P3：秒杀
│       ├── coupon/                     # P4：抢券
│       ├── points/                     # P5：积分
│       └── es/                         # P6：ES 搜索
│
├── src/main/resources/
│   ├── application.yml                 # 应用配置
│   └── db/init.sql                     # 数据库初始化脚本
│
├── pom.xml                             # Maven 依赖
├── TEACHING.md                         # 教学约定文档
├── 架构复盘-四步法.md                  # 架构演进文档
└── README.md                           # 本文件
```

---

## 🎯 核心设计亮点

### 1. 防超卖：乐观锁 + Lua 原子脚本

```java
// P2 普通订单：一条 SQL 防超卖
@Update("UPDATE sku SET stock = stock - #{qty} WHERE id = #{skuId} AND stock >= #{qty}")

// P3 秒杀：Lua 脚本原子执行
String lua = "local stock = redis.call('GET', KEYS[1]) " +
             "if stock <= 0 then return -1 end " +
             "if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then return 0 end " +
             "redis.call('DECR', KEYS[1]) " +
             "redis.call('SADD', KEYS[2], ARGV[1]) " +
             "return 1";
```

### 2. 用户身份：JWT + ThreadLocal

```java
// 过滤器写入（必须清理！）
UserContext.set(userId);
try {
    chain.doFilter(request, response);
} finally {
    UserContext.clear();  // ⚠️ 不清理会串号
}
```

### 3. 事务 + MQ：AFTER_COMMIT 保证顺序

```java
// 事务提交后才发 MQ，避免 Consumer 查到旧数据
@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
public void onOrderCreated(OrderCreatedEvent event) {
    orderDelayProducer.sendDelayMessage(...);  // 延迟 30 分钟
    cartService.clear(userId);                 // 清购物车
}
```

### 4. 缓存防护：布隆 + Caffeine + SETNX

```
请求进来：
  ① 布隆过滤器 → 不存在直接返回（防穿透）
  ② Caffeine 本地缓存 → 命中直接返回
  ③ Redis 缓存 → 命中反序列化返回
  ④ SETNX 互斥锁 → 只有一个线程查 DB（防击穿）
  ⑤ DB 兜底
```

---

## 📚 学习路径

建议按照 P0 → P7 的顺序逐个阶段学习：

| 阶段 | 学习重点 | 面试题 |
|------|---------|--------|
| P0 | JWT 原理、ThreadLocal 清理 | ThreadLocal 内存泄漏？JWT 防篡改？ |
| P1 | BigDecimal、逻辑删除、分页插件 | double 精度问题？MyBatis-Plus 分页失效？ |
| P2 | 乐观锁、事务边界、延迟队列 | 超卖怎么防？AFTER_COMMIT 为什么必要？ |
| P3 | Lua 原子性、MQ 削峰 | 为什么用 Lua 不用分布式锁？ |
| P4 | 复用架构、场次隔离 | 抢券和秒杀有什么异同？ |
| P5 | MQ 幂等、原子 update | 积分翻倍怎么防？ |
| P6 | ES 倒排索引、IK 分词 | LIKE 为什么慢？倒排索引是什么？ |
| P7 | 布隆过滤器、缓存一致性 | 穿透/击穿/雪崩分别是什么？ |

详细文档请查看：[架构复盘-四步法.md](./架构复盘-四步法.md)

---

## 🔧 常见问题

### Q1: 启动报错 `Could not open JDBC Connection`
**A:** 检查 `application.yml` 中的 MySQL 连接配置，确保数据库已创建。

### Q2: 分页查询返回全量数据
**A:** 检查是否引入 `mybatis-plus-jsqlparser` 依赖，并在 `MyBatisPlusConfig` 中注册分页插件。

### Q3: Redis 缓存不生效
**A:** 检查 Redis 是否启动，以及 `StringRedisTemplate` 是否正确注入。

### Q4: MQ 消息消费失败
**A:** 检查 RabbitMQ 是否启动，队列是否正确创建，Consumer 是否加了 `@Component`。

---

## 📄 许可证

MIT License - 自由学习和使用，欢迎 Star ⭐

---

## 🙏 致谢

本项目参考了多家电商系统的架构设计，仅供学习交流使用。

---

<div align="center">
  Made with ❤️ by sujian-mall
</div>
