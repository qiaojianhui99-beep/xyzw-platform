package com.xyzw.helper.model.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/** 确认将微信扫码解析出的角色加密入库（唯一凭据获取途径，platform 固定为 wechat）。 */
public record WechatQrConfirmRequest(
        UUID targetTokenId,
        @NotEmpty(message = "请至少选择一个角色")
        @Size(max = 50, message = "单次最多导入 50 个角色")
        List<@Valid Selection> selections) {

    public record Selection(
            @NotBlank(message = "roleId 不能为空")
            @Size(max = 64, message = "roleId 最长 64 字符")
            String roleId,
            long serverId,
            @NotBlank(message = "账号名称不能为空")
            @Size(max = 128, message = "账号名称最长 128 字符")
            String accountName) {
    }
}
