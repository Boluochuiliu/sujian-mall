package com.sujian.module.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.sujian.common.exception.BizException;
import com.sujian.common.util.JwtUtil;
import com.sujian.module.member.entity.MemberLevelConfig;
import com.sujian.module.member.mapper.MemberLevelConfigMapper;
import com.sujian.module.user.dto.LoginRequest;
import com.sujian.module.user.dto.LoginResponse;
import com.sujian.module.user.dto.UserInfoVO;
import com.sujian.module.user.dto.RegisterRequest;
import com.sujian.module.user.entity.User;
import com.sujian.module.user.mapper.UserMapper;
import com.sujian.module.user.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

/**
 * 用户服务实现类
 *
 * <p><b>Service 层的职责：</b></p>
 * <pre>
 * Service 层是业务逻辑的核心，负责：
 *   1. 业务规则校验（如：用户名是否重复、密码是否正确）
 *   2. 数据持久化（调用 Mapper 操作数据库）
 *   3. 调用其他 Service（如：下单时调用库存服务）
 *   4. 事务控制（@Transactional）
 *
 * Controller 只是"门卫"，Service 才是"大脑"。
 * </pre>
 *
 * <p><b>注解说明：</b></p>
 * <ul>
 *   <li>{@code @Service}：标记为 Spring Bean，可被注入到其他类</li>
 *   <li>{@code @RequiredArgsConstructor}：Lombok 自动生成构造器，注入所有 final 字段</li>
 *   <li>{@code @Transactional}：标记方法需要事务支持（注册和登录不需要，所以没加）</li>
 * </ul>
 */
@Service                          // 标记为 Service 层组件
@RequiredArgsConstructor         // Lombok：为所有 final 字段生成构造器
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;                              // 用户数据访问层
    private final JwtUtil jwtUtil;                                     // JWT 工具类（生成/解析 Token）
    private final PasswordEncoder passwordEncoder;                    // 密码编码器
    private final MemberLevelConfigMapper memberLevelConfigMapper;    // 会员等级配置 Mapper

    /**
     * 用户注册
     *
     * <p><b>业务规则：</b></p>
     * <ol>
     *   <li>用户名不能重复（查询数据库）</li>
     *   <li>密码必须 BCrypt 加密后存储</li>
     *   <li>新注册用户 role 固定为 USER（不能自选）</li>
     *   <li>新注册用户 level_code 固定为 REGULAR</li>
     *   <li>新注册用户 points_balance 初始为 0</li>
     *   <li>新注册用户 total_spent 初始为 0</li>
     * </ol>
     *
     * <p><b>为什么不用 @Transactional？</b></p>
     * 注册只有一条 INSERT 语句，不存在事务问题。
     * 只有在涉及多表操作（如：下单→扣库存→写订单）时才需要事务。
     *
     * @param request 注册请求
     * @throws BizException 用户名已存在时抛出
     */
    @Override
    public void register(RegisterRequest request) {
        // 步骤1：检查用户名是否已存在
        // LambdaQueryWrapper：MyBatis-Plus 提供的类型安全查询构建器
        // .eq(User::getUsername, request.getUsername())：等价于 WHERE username = ?
        Long count = userMapper.selectCount(
            new LambdaQueryWrapper<User>()
                .eq(User::getUsername, request.getUsername())
        );

        // 如果 count > 0，说明用户名已存在，抛出业务异常
        if (count > 0) {
            throw new BizException("用户名已存在");
        }

        // 步骤2：构建新用户对象
        User user = new User();
        user.setUsername(request.getUsername());

        // ⚠️ 关键：密码必须加密存储！
        // passwordEncoder.encode() 使用 BCrypt 算法生成哈希值
        // 同一个密码每次加密结果不同（因为自动加盐）
        user.setPassword(passwordEncoder.encode(request.getPassword()));

        // 固定字段：新注册用户角色为 USER，等级为 REGULAR
        user.setRole("USER");
        user.setLevelCode("REGULAR");
        user.setPointsBalance(0);
        user.setTotalSpent(BigDecimal.ZERO);
        user.setStatus(1);  // 正常状态

        // 步骤3：插入数据库
        userMapper.insert(user);

        // insert() 方法执行后，user.getId() 会被自动填充（因为配置了 IdType.AUTO）
    }

    /**
     * 用户登录
     *
     * <p><b>业务规则：</b></p>
     * <ol>
     *   <li>根据用户名查询用户</li>
     *   <li>验证密码（BCrypt matches）</li>
     *   <li>检查账号状态（是否被禁用）</li>
     *   <li>生成 JWT Token</li>
     *   <li>返回 Token 和用户基本信息</li>
     * </ol>
     *
     * <p><b>为什么密码验证用 matches() 而不是自己比较？</b></p>
     * <pre>
     * BCrypt 是单向哈希，无法逆向解密。
     * 验证方式是：将用户输入的明文密码再次加密，与数据库中的哈希值比较。
     *
     * passwordEncoder.matches(plaintext, hashed) {
     *   1. 从 hashed 中提取盐值
     *   2. 用同样的算法和盐值加密 plaintext
     *   3. 比较两个哈希值是否相同
     * }
     * </pre>
     *
     * @param request 登录请求
     * @return 登录响应（包含 Token）
     * @throws BizException 用户名不存在、密码错误、账号被禁用时抛出
     */
    @Override
    public LoginResponse login(LoginRequest request) {
        // 步骤1：根据用户名查询用户
        // 注意：这里用 selectOne，如果查到多条或 0 条会抛异常
        // 但我们用 LambdaQueryWrapper 限制 username 唯一，所以最多 1 条
        User user = userMapper.selectOne(
            new LambdaQueryWrapper<User>()
                .eq(User::getUsername, request.getUsername())
        );

        // 用户不存在 → 抛出异常（统一提示"用户名或密码错误"，不暴露"用户不存在"）
        if (user == null) {
            throw new BizException("用户名或密码错误");
        }

        // 步骤2：验证密码
        // matches() 方法内部会重新加密 plaintext，然后与 stored hash 比较
        if (!passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BizException("用户名或密码错误");
        }

        // 步骤3：检查账号状态
        if (user.getStatus() != 1) {
            throw new BizException("账号已被禁用，请联系管理员");
        }

        // 步骤4：生成 JWT Token
        String token = jwtUtil.generate(user.getId(), user.getUsername(), user.getRole());

        // 步骤5：构建登录响应
        LoginResponse response = new LoginResponse();
        response.setToken(token);
        response.setUserId(user.getId());
        response.setLevelCode(user.getLevelCode());
        response.setRole(user.getRole());

        return response;
    }

    /**
     * 获取当前用户信息
     *
     * <p><b>业务逻辑：</b></p>
     * <ol>
     *   <li>根据 userId 查询用户</li>
     *   <li>根据 levelCode 查询会员等级配置</li>
     *   <li>组装 UserInfoVO 返回</li>
     * </ol>
     *
     * <p><b>为什么需要关联查询会员等级？</b></p>
     * sys_user 表只存了 level_code（如"SILVER"），
     * 但前端需要显示等级名称（"银卡会员"）和折扣率（0.95）。
     * 这些信息存在 member_level_config 表中，需要关联查询。
     *
     * @param userId 用户 ID（从 UserContext 获取）
     * @return 用户信息 VO
     * @throws BizException 用户不存在时抛出
     */
    @Override
    public UserInfoVO getUserInfo(Long userId) {
        // 步骤1：查询用户
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException("用户不存在");
        }

        // 步骤2：查询会员等级配置
        // selectByCode() 是自定义方法（见 MemberLevelConfigMapper）
        MemberLevelConfig levelConfig = memberLevelConfigMapper.selectByCode(user.getLevelCode());

        // 步骤3：组装 VO
        UserInfoVO vo = new UserInfoVO();
        vo.setId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setPhone(user.getPhone());
        vo.setEmail(user.getEmail());
        vo.setLevelCode(user.getLevelCode());
        vo.setPointsBalance(user.getPointsBalance());
        vo.setRole(user.getRole());
        vo.setTotalSpent(user.getTotalSpent() != null ? user.getTotalSpent() : BigDecimal.ZERO);
        vo.setStatus(user.getStatus());
        vo.setCreatedAt(user.getCreatedAt());

        // 如果等级配置存在，填充等级名称和折扣率
        if (levelConfig != null) {
            vo.setLevelName(levelConfig.getName());
            vo.setDiscount(levelConfig.getDiscount());
        } else {
            // 兜底：如果配置表中没有该等级，使用默认值
            vo.setLevelName("普通会员");
            vo.setDiscount(BigDecimal.ONE);  // 1.00 表示无折扣
        }

        return vo;
    }
}
