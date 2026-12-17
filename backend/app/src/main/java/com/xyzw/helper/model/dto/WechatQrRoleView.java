package com.xyzw.helper.model.dto;

/** 微信扫码后解析出的可选游戏角色（不含任何凭据或 combUser）。 */
public record WechatQrRoleView(
        String roleId,
        long serverId,
        long serverNum,
        int roleIndex,
        String serverName,
        String name,
        long power) {
}
