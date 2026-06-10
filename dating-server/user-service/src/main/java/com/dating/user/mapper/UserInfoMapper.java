package com.dating.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.dating.user.entity.UserInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface UserInfoMapper extends BaseMapper<UserInfo> {

    // MySQL JSON 列:CAST 成 JSON 类型再写入。updated_at 走 NOW(6) 与其它写路径一致。
    // userId 是业务主键 user_info.user_id(BizIdGenerator 生成),不是物理 id。
    @Update("UPDATE user_info SET custom_avatar = CAST(#{json} AS JSON), updated_at = NOW(6) "
            + "WHERE user_id = #{userId} AND deleted = false")
    int updateCustomAvatarJson(@Param("userId") Long userId, @Param("json") String json);
}
