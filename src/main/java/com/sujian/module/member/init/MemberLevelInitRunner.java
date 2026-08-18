package com.sujian.module.member.init;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sujian.module.member.entity.MemberLevelConfig;
import com.sujian.module.member.enums.MemberLevelEnum;
import com.sujian.module.member.mapper.MemberLevelConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/**
 * 会员等级配置初始化 Runner
 *
 * <p>应用启动时执行一次，将 4 个等级配置写入 member_level_config 表。
 * 使用幂等逻辑：如果已有数据则跳过，避免重复插入。</p>
 *
 * <p>对应规格：
 * REGULAR  普通会员  无折扣   门槛 0 元
 * SILVER   银卡会员  95 折   门槛 500 元
 * GOLD     金卡会员  9 折    门槛 2000 元
 * BLACK    黑卡会员  85 折   门槛 5000 元
 * </p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemberLevelInitRunner implements CommandLineRunner {

    private final MemberLevelConfigMapper memberLevelConfigMapper;

    @Override
    public void run(String... args) {
        // 幂等检查：如果已有数据则跳过
        Long count = memberLevelConfigMapper.selectCount(null);
        if (count > 0) {
            log.info("会员等级配置已存在（{} 条），跳过初始化", count);
            return;
        }

        List<MemberLevelConfig> configs = Arrays.stream(MemberLevelEnum.values())
                .map(level -> {
                    MemberLevelConfig config = new MemberLevelConfig();
                    config.setCode(level.getCode());
                    config.setName(level.getName());
                    config.setDiscount(java.math.BigDecimal.valueOf(level.getDiscount()));
                    config.setThreshold(java.math.BigDecimal.valueOf(level.getThreshold()));
                    config.setSort(level.ordinal());
                    return config;
                })
                .toList();

        configs.forEach(memberLevelConfigMapper::insert);
        log.info("会员等级配置初始化成功，共 {} 条：{}", configs.size(),
                configs.stream().map(MemberLevelConfig::getName).toList());
    }
}
