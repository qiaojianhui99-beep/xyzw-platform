package com.xyzw.helper.integration.wechat;

import java.util.List;
import java.util.Map;

/**
 * 微信开放平台扫码 + Hortor 游戏登录上游适配器接口。
 * 生产使用 {@link HttpWechatGameGateway}；测试通过 Mock 隔离外网。
 */
public interface WechatGameGateway {

    QrFetchResult fetchQrCode();

    QrPollResult pollQrStatus(String wxUuid);

    Map<String, Object> loginHortor(String wxCode);

    List<WechatGameRole> fetchServerRoles(byte[] lxLoginBin);

    Map<String, Object> exchangeRoleAuth(byte[] lxRoleBin);

    enum PollStatus {
        PENDING,
        SCANNED,
        CONFIRMED,
        EXPIRED
    }

    record QrFetchResult(String wxUuid, String qrImageDataUrl) {
    }

    record QrPollResult(PollStatus status, String code, String nickname) {
    }

    record WechatGameRole(String roleId, long serverId, long serverNum, int roleIndex,
                          String serverName, String name, long power) {
    }
}
