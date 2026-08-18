package com.sujian.config;

import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import com.fasterxml.jackson.datatype.jsr310.deser.LocalDateTimeDeserializer;
import com.fasterxml.jackson.datatype.jsr310.ser.LocalDateTimeSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Redis 配置类
 *
 * <p><b>P2 购物车模块使用 Redis：</b></p>
 * <pre>
 * 购物车存储方案（调研结论，见 docs/P2技术选型调研.md）：
 *   StringRedisTemplate + 手动 Jackson 序列化
 *
 * 为什么不用自定义 RedisTemplate Bean？
 *   Spring Boot 的 RedisAutoConfiguration 已经自动配置了 StringRedisTemplate，
 *   它的 key/value 都是 String 类型，天然适合我们"手动序列化 JSON"的方案，
 *   所以不需要再自定义 RedisTemplate Bean（避免序列化器冲突）。
 * </pre>
 *
 * <p><b>Jackson 序列化规则：</b></p>
 * <ol>
 *   <li><b>Long 精度丢失</b>：JavaScript 最大安全整数是 2^53，
 *       超过这个值的 Long 在 JSON 序列化后会丢失精度。
 *       解决方案：将 Long 序列化为 String。</li>
 *   <li><b>LocalDateTime 格式化</b>：默认序列化为数组 [2026, 8, 12, 14, 30, 25]，
 *       不便于阅读。解决方案：格式化为 "yyyy-MM-dd HH:mm:ss" 字符串。</li>
 * </ol>
 */
@Configuration
public class RedisConfig {

    private static final DateTimeFormatter FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 自定义 Jackson 序列化规则
     *
     * <p><b>注意：</b>此 Bean 影响的是全局的 Jackson ObjectMapper，
     * 包括购物车 JSON 序列化（CartServiceImpl 中使用的 ObjectMapper）。</p>
     *
     * @return 自定义的 Jackson 配置
     */
    @Bean
    public Jackson2ObjectMapperBuilderCustomizer jackson2ObjectMapperBuilderCustomizer() {
        return builder -> {
            // Long → String，防止前端 JS 精度丢失
            SimpleModule longModule = new SimpleModule();
            longModule.addSerializer(Long.class, ToStringSerializer.instance);
            longModule.addSerializer(Long.TYPE, ToStringSerializer.instance);
            builder.modules(longModule);

            // LocalDateTime 序列化/反序列化
            SimpleModule dateModule = new SimpleModule();
            dateModule.addSerializer(LocalDateTime.class, new LocalDateTimeSerializer(FORMATTER));
            dateModule.addDeserializer(LocalDateTime.class, new LocalDateTimeDeserializer(FORMATTER));
            builder.modules(dateModule);
        };
    }
}
