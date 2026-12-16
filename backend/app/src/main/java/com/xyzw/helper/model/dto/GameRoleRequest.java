package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 游戏角色创建/更新请求（归属由路径 token 与当前用户决定，不接受客户端传 userId）。 */
public record GameRoleRequest(
        @NotBlank @Size(max = 64, message = "角色标识最长 64 字符") String roleKey,
        @Size(max = 128, message = "昵称最长 128 字符") String nickname,
        @Size(max = 64, message = "服务器最长 64 字符") String server) {
}
