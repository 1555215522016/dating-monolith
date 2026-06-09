package com.dating.user.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface UserCredentialMapper {

    @Insert("INSERT INTO user_credential (user_id, phone_e164, password_hash, created_at, updated_at) "
            + "VALUES (#{userId}, #{phoneE164}, #{passwordHash}, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))")
    void insert(@Param("userId") long userId,
                @Param("phoneE164") String phoneE164,
                @Param("passwordHash") String passwordHash);

    @Select("SELECT COUNT(*) FROM user_credential WHERE user_id = #{userId}")
    long countByUserId(@Param("userId") long userId);

    @Select("SELECT user_id AS userId, password_hash AS passwordHash "
            + "FROM user_credential WHERE phone_e164 = #{phoneE164} LIMIT 1")
    CredentialRow findByPhone(@Param("phoneE164") String phoneE164);

    class CredentialRow {
        private long userId;
        private String passwordHash;

        public long getUserId() {
            return userId;
        }

        public void setUserId(long userId) {
            this.userId = userId;
        }

        public String getPasswordHash() {
            return passwordHash;
        }

        public void setPasswordHash(String passwordHash) {
            this.passwordHash = passwordHash;
        }
    }
}
