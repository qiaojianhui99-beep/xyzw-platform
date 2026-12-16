package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 单条待导入 Token：credential 为明文，仅用于预览/确认请求体，禁止写日志。 */
public record TokenImportEntry(
        @NotBlank @Size(max = 32, message = "平台标识最长 32 字符") String platform,
        @NotBlank @Size(max = 128, message = "账号最长 128 字符") String accountName,
        @NotBlank @Size(max = 2048, message = "凭据最长 2048 字符") String credential) {
}
