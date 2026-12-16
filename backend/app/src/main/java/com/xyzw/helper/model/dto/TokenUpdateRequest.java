package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** credential 为空表示只更新平台/账号；非空则轮换凭据并重新加密。 */
public record TokenUpdateRequest(
        @NotBlank @Size(max = 32, message = "平台标识最长 32 字符") String platform,
        @NotBlank @Size(max = 128, message = "账号最长 128 字符") String accountName,
        @Size(min = 1, max = 2048, message = "凭据长度须为 1~2048 字符") String credential) {
}
