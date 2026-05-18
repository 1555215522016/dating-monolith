package com.dating.common.bizid;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface BizIdSeqMapper {

    @Select("""
            INSERT INTO biz_id_seq(table_name, date_part, seq) VALUES (#{tableName}, #{datePart}, 1)
            ON DUPLICATE KEY UPDATE seq = biz_id_seq.seq + 1
            """)
    void upsertAndIncrement(@Param("tableName") String tableName,
                            @Param("datePart") int datePart);

    @Select("""
            SELECT seq FROM biz_id_seq WHERE table_name = #{tableName} AND date_part = #{datePart}
            """)
    Long currentSeq(@Param("tableName") String tableName,
                    @Param("datePart") int datePart);
}
