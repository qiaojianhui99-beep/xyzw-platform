package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.Size;

/** 更新通知端点：字段均为可选；提供 url 时会重新校验并覆盖密文。 */
public record NotificationEndpointUpdateRequest(
        @Size(max = 100, message = "通知名称最长 100 字符") String name,
        @Size(max = 2048, message = "通知地址最长 2048 字符") String url,
        Boolean enabled) {
}
