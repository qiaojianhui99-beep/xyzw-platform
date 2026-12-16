package com.xyzw.helper.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Token 保险箱主密钥配置：Base64 编码的 32 字节密钥，由环境变量 XYZW_TOKEN_MASTER_KEY 注入。 */
@Validated
@ConfigurationProperties("xyzw.token")
public record XyzwTokenCryptoProperties(@NotBlank String masterKey) {
}
