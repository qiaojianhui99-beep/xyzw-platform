package com.xyzw.helper.model.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import lombok.Data;

import java.util.UUID;

/** 游戏内角色（区别于平台权限 user_roles）。 */
@Data
@Table("game_roles")
public class GameRoleEntity {
    @Id
    private UUID id;
    private UUID tokenId;
    private String roleKey;
    private String nickname;
    private String server;
}
