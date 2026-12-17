package com.xyzw.helper.model.dto;

import java.util.List;
import java.util.UUID;

/** 微信扫码会话视图：绝不包含 wxCode、combUser 或明文游戏凭据。 */
public record WechatQrSessionView(
        UUID sessionId,
        String status,
        String qrImageDataUrl,
        long expiresInSeconds,
        String nickname,
        List<WechatQrRoleView> roles) {
}
