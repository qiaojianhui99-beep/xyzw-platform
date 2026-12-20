package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 创建通知端点：URL 只在创建/更新请求中进入后端，校验后立即 AES-GCM 加密保存。 */
public record NotificationEndpointCreateRequest(
        @NotBlank @Size(max = 100, message = "通知名称最长 100 字符") String name,
        @NotBlank @Size(max = 32, message = "通知类型最长 32 字符") String kind,
        @NotBlank @Size(max = 2048, message = "通知地址最长 2048 字符") String url,
        Boolean enabled) {
}
