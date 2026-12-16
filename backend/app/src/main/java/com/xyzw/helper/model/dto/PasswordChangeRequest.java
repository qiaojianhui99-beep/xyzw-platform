package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 改密请求（§3.5）：新密码与注册同强度约束。 */
public record PasswordChangeRequest(
        @NotBlank String oldPassword,
        @NotBlank
        @Size(min = 8, max = 64, message = "密码长度须为 8~64 字符")
        @Pattern(regexp = ".*[A-Za-z].*", message = "密码必须包含字母")
        @Pattern(regexp = ".*\\d.*", message = "密码必须包含数字")
        String newPassword) {

    /** UTF-8 编码后 ≤72 字节（BCrypt 限制）。 */
    public boolean newPasswordBytesWithinLimit() {
        return newPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72;
    }
}
