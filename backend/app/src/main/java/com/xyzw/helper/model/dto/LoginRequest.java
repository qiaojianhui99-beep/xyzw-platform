package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;

/** 登录请求（§3.2）：错误统一 BAD_CREDENTIALS，不泄露账号是否存在。 */
public record LoginRequest(
        @NotBlank String username,
        @NotBlank String password) {

    public String normalizedUsername() {
        return username.toLowerCase(java.util.Locale.ROOT);
    }
}
