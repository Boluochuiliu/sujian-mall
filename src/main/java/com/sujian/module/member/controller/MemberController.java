package com.sujian.module.member.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sujian.common.result.R;
import com.sujian.common.util.UserContext;
import com.sujian.module.member.dto.MemberLevelVO;
import com.sujian.module.member.entity.MemberLevelConfig;
import com.sujian.module.member.mapper.MemberLevelConfigMapper;
import com.sujian.module.user.entity.User;
import com.sujian.module.user.mapper.UserMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * 会员等级控制器
 *
 * <p><b>接口列表（对齐前端 src/api/member.ts）：</b></p>
 * <table border="1">
 *   <tr><th>接口</th><th>方法</th><th>说明</th></tr>
 *   <tr><td>GET /api/member/level</td><td>当前用户等级</td><td>含折扣率、累计消费、下一等级进度</td></tr>
 *   <tr><td>GET /api/member/config</td><td>等级配置列表</td><td>所有等级的门槛/折扣（会员页展示）</td></tr>
 * </table>
 *
 * <p><b>权限：</b>需要登录（/api/** authenticated()）。</p>
 *
 * <p><b>💡 P2 订单模块为什么需要这两个接口？</b></p>
 * <pre>
 * 前端下单页（OrderSubmitView）需要：
 *   1. memberStore.discount → 展示会员价（原价 × 折扣率）
 *   2. memberStore.totalSpent → 计算升级进度
 * 下单时后端也会用 MemberLevelConfigMapper.selectByCode() 计算折扣价，
 * 两者数据源相同（member_level_config 表），保证前后端价格一致。
 * </pre>
 */
@RestController
@RequestMapping("/api/member")
@RequiredArgsConstructor
@Tag(name = "会员等级", description = "会员等级信息接口")
public class MemberController {

    private final MemberLevelConfigMapper memberLevelConfigMapper;
    private final UserMapper userMapper;

    /**
     * 获取当前用户会员等级信息
     *
     * <p><b>升级进度计算：</b></p>
     * <pre>
     * progress = min(totalSpent / nextThreshold × 100, 100)
     *
     * 例：银卡会员（门槛500）累计消费 300，下一等级金卡门槛 2000
     *   progress = 300 / 2000 × 100 = 15%
     * </pre>
     *
     * @return 会员等级信息（含下一等级进度）
     */
    @GetMapping("/level")
    @Operation(summary = "当前会员等级", description = "返回当前用户的等级、折扣率、升级进度")
    public R<MemberLevelVO> getLevel() {
        Long userId = UserContext.get();
        User user = userMapper.selectById(userId);
        if (user == null) {
            return R.fail("用户不存在");
        }

        // 查询所有等级配置（按 sort 升序：REGULAR < SILVER < GOLD < BLACK）
        List<MemberLevelConfig> configs = memberLevelConfigMapper.selectList(
                new LambdaQueryWrapper<MemberLevelConfig>()
                        .orderByAsc(MemberLevelConfig::getSort));

        // 找到当前等级配置
        MemberLevelConfig current = configs.stream()
                .filter(c -> c.getCode().equals(user.getLevelCode()))
                .findFirst()
                .orElse(null);

        MemberLevelVO vo = new MemberLevelVO();
        vo.setLevelCode(user.getLevelCode());
        vo.setLevelName(current != null ? current.getName() : "普通会员");
        vo.setDiscount(current != null ? current.getDiscount() : BigDecimal.ONE);
        vo.setTotalSpent(user.getTotalSpent() != null ? user.getTotalSpent() : BigDecimal.ZERO);

        // 计算下一等级（当前等级的下一个配置项）
        if (current != null) {
            MemberLevelConfig next = configs.stream()
                    .filter(c -> c.getSort() > current.getSort())
                    .findFirst()
                    .orElse(null);

            if (next != null) {
                MemberLevelVO.NextLevelVO nextVO = new MemberLevelVO.NextLevelVO();
                nextVO.setCode(next.getCode());
                nextVO.setName(next.getName());
                nextVO.setThreshold(next.getThreshold());

                // 进度 = 累计消费 / 下一门槛 × 100（不超过 100）
                BigDecimal progress = vo.getTotalSpent()
                        .divide(next.getThreshold(), 4, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100))
                        .min(BigDecimal.valueOf(100));
                nextVO.setProgress(progress);
                vo.setNextLevel(nextVO);
            }
        }

        return R.ok(vo);
    }

    /**
     * 获取会员等级配置列表
     *
     * @return 所有等级的配置（等级码/名称/折扣率/门槛）
     */
    @GetMapping("/config")
    @Operation(summary = "会员等级配置", description = "返回所有会员等级的门槛和折扣信息")
    public R<List<MemberLevelConfig>> getConfig() {
        List<MemberLevelConfig> configs = memberLevelConfigMapper.selectList(
                new LambdaQueryWrapper<MemberLevelConfig>()
                        .orderByAsc(MemberLevelConfig::getSort));
        return R.ok(configs);
    }
}
