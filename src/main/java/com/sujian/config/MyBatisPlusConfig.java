package com.sujian.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 配置
 *
 * <p><b>📌 官方推荐的分页配置方式（v3.5.9+）：</b></p>
 * <pre>
 * 1. 引入可选模块 mybatis-plus-jsqlparser（见 pom.xml）
 *    —— 从 v3.5.9 起 PaginationInnerInterceptor 被拆分为独立模块，
 *       必须单独引入后才能使用分页插件。
 *
 * 2. 手动创建 MybatisPlusInterceptor Bean，并通过 addInnerInterceptor()
 *    添加需要的 InnerInterceptor（分页、乐观锁等）。
 *
 *    参考官方文档：https://baomidou.com/plugins/pagination/
 * </pre>
 *
 * <p><b>⚠️ 常见坑（v3.5.9 之前的老教程写法，不要照抄）：</b></p>
 * <pre>
 * 1. 直接声明 PaginationInnerInterceptor 单个 Bean ❌
 *    —— 在 3.5.x 中，InnerInterceptor 必须挂在 MybatisPlusInterceptor 下，
 *      单独声明不会生效（或编译报错，取决于是否引入 jsqlparser 模块）。
 *
 * 2. 只声明 OptimisticLockerInnerInterceptor Bean 依赖自动装配 ❌
 *    —— MybatisPlusInnerInterceptorAutoConfiguration 会自动把 InnerInterceptor
 *       Bean 组装成 MybatisPlusInterceptor，但分页插件需要 JSQLParser，
 *       依赖自动装配时如果缺少 jsqlparser 模块，分页仍然不生效。
 *
 * 3. 分页插件不是最后一个 addInnerInterceptor ❌
 *    —— 官方明确：使用多个插件时，分页插件要放到执行链最后，
 *      否则 COUNT SQL 计算会不准确。
 * </pre>
 *
 * <p><b>💡 为什么分页需要插件（设计意图）：</b></p>
 * <pre>
 * MyBatis-Plus 的 selectPage(IPage, Wrapper) 底层会执行两条 SQL：
 *   1. SELECT COUNT(*) ...   —— 算总记录数（填充 total 字段）
 *   2. SELECT ... LIMIT x,y  —— 取当前页数据
 *
 * 这两条 SQL 的改写必须由 PaginationInnerInterceptor 在 SQL 执行前拦截完成。
 * 没有插件时，selectPage 退化成 selectList，返回全量数据且 total=0。
 * </pre>
 */
@Configuration
public class MyBatisPlusConfig {

    /**
     * 注册 MyBatis-Plus 拦截器链（官方推荐写法）
     *
     * <p><b>执行链顺序（官方要求分页放最后）：</b></p>
     * <ol>
     *   <li>乐观锁拦截器（P2 订单扣库存、P5 积分扣减会用到）</li>
     *   <li>分页拦截器（⚠️ 必须最后一个添加）</li>
     * </ol>
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();

        // 1. 乐观锁：解决并发场景下的数据覆盖问题（配合实体类 @Version 字段）
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());

        // 2. 分页插件：必须指定 DbType，分页 SQL 才能正确生成
        //    ⚠️ 如果配置多个插件，切记分页最后添加（官方文档原话）
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));

        return interceptor;
    }
}
