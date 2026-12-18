package com.xyzw.helper.integration.wechat;

import java.util.List;
import java.util.Map;

/**
 * 微信开放平台扫码 + Hortor 游戏登录上游适配器接口。
 * 生产使用 {@link HttpWechatGameGateway}；测试通过 Mock 隔离外网。
 */
public interface WechatGameGateway {

    QrFetchResult fetchQrCode();

    default QrPollResult pollQrStatus(String wxUuid) {
        return pollQrStatus(wxUuid, null);
    }

    /**
     * 轮询微信扫码状态。当已处于 SCANNED（404）时传 {@code lastErrCode = 404}，
     * 微信长轮询将挂起并在用户点击“确认登录”瞬间返回 405，避免立即回吐 404 导致额外等待。
     */
    QrPollResult pollQrStatus(String wxUuid, Integer lastErrCode);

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
