package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 注册请求（§3.1）：格式校验交给 Bean Validation，业务校验在服务层。 */
public record RegisterRequest(
        @NotBlank
        @Pattern(regexp = "[a-zA-Z0-9_.-]{4,64}", message = "用户名须为 4~64 位字母数字或 _ . -")
        String username,
        @NotBlank
        @Size(min = 8, max = 64, message = "密码长度须为 8~64 字符")
        @Pattern(regexp = ".*[A-Za-z].*", message = "密码必须包含字母")
        @Pattern(regexp = ".*\\d.*", message = "密码必须包含数字")
        String password,
        @Size(max = 64, message = "显示名最长 64 字符")
        String displayName) {

    public String normalizedUsername() {
        return username.toLowerCase(java.util.Locale.ROOT);
    }

    /** UTF-8 编码后 ≤72 字节（BCrypt 限制），字符数校验无法覆盖。 */
    public boolean passwordBytesWithinLimit() {
        return password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72;
    }
}
