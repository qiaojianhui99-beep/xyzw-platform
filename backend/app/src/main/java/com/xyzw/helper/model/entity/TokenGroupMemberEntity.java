package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.util.UUID;

/** 复合主键关系表；业务写入统一走 Mapper 显式 SQL 以携带 user_id 归属列。 */
@Data
@Table("token_group_members")
public class TokenGroupMemberEntity {
    @Id
    private UUID groupId;
    @Id
    private UUID tokenId;
    private UUID userId;
}
