package com.sujian.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.elasticsearch.client.ClientConfiguration;
import org.springframework.data.elasticsearch.client.elc.ElasticsearchConfiguration;

/**
 * Elasticsearch 连接配置
 *
 * <p><b>P6 阶段启用。</b></p>
 *
 * <p><b>💡 为什么继承 ElasticsearchConfiguration？</b></p>
 * <pre>
 * Spring Data ES 提供了两种配置方式：
 *   1. application.yml 的 spring.elasticsearch.uris（Boot 自动配置，够用但不灵活）
 *   2. 继承 ElasticsearchConfiguration 手动配置（本项目用这种）
 *
 * 手动配置的好处：
 *   - 能加连接超时、SSL、用户名密码等高级配置（ClientConfiguration 提供）
 *   - 配置集中在一个类里，教学更清晰
 * </pre>
 *
 * <p><b>⚠️ 为什么这里不初始化索引？</b></p>
 * 索引初始化需要注入 EsSearchService，而 EsSearchService 又依赖本类提供的
 * ElasticsearchOperations —— 会形成循环依赖。所以索引初始化独立放在
 * EsIndexInitializer（ApplicationRunner）里，启动完成后执行。
 * </p>
 */
@Configuration
public class ESConfig extends ElasticsearchConfiguration {

    @Value("${spring.elasticsearch.uris}")
    private String uris;

    @Override
    public ClientConfiguration clientConfiguration() {
        // ⚠️ connectedTo 只接受 "host:port" 格式（如 localhost:9200），
        // 而 application.yml 的 spring.elasticsearch.uris 是 "http://localhost:9200"（带协议）。
        // 这里剥掉协议前缀，避免把 "http://localhost:9200" 整个当主机名去 DNS 解析。
        String hostPort = uris.replaceFirst("^https?://", "");
        return ClientConfiguration.builder()
                .connectedTo(hostPort)
                .build();
    }
}
