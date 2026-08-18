package com.sujian.module.member.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sujian.module.member.entity.MemberLevelConfig;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 会员等级配置 Mapper
 */
@Mapper
public interface MemberLevelConfigMapper extends BaseMapper<MemberLevelConfig> {

    /**
     * 根据等级码查询配置
     */
    @Select("SELECT * FROM member_level_config WHERE code = #{code} LIMIT 1")
    MemberLevelConfig selectByCode(String code);
}
