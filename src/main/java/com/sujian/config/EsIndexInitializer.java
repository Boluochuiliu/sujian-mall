package com.sujian.config;

import com.sujian.module.product.es.EsSearchService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * ES 索引初始化器（应用启动完成后执行）
 *
 * <p><b>💡 为什么单独一个类而不是放在 ESConfig？</b></p>
 * <pre>
 * ESConfig 负责提供 ElasticsearchOperations（继承 ElasticsearchConfiguration 生成）。
 * 如果索引初始化也放 ESConfig，就要注入 EsSearchService，
 * 而 EsSearchService 又依赖 ElasticsearchOperations（来自 ESConfig）
 * —— 形成循环依赖（Bean 创建死锁）。
 *
 * 独立成 ApplicationRunner 组件：
 *   启动 → Spring 容器先完成所有 Bean 创建 → 再执行本组件的 run()
 *   → 确保 sujian_product 索引存在
 * </pre>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EsIndexInitializer implements ApplicationRunner {

    private final EsSearchService esSearchService;

    @Override
    public void run(ApplicationArguments args) {
        esSearchService.ensureIndex();
        log.info("[ES] 索引初始化完成");
    }
}
