package com.xyzw.helper.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/** 安全组件参数；JWT 密钥启动时校验长度，不达标直接启动失败（docs/03-AUTH-DESIGN.md §3.3）。 */
@Validated
@ConfigurationProperties("xyzw.security")
public record XyzwSecurityProperties(
        @NotBlank String jwtSecret,
        @NotNull @DefaultValue("15m") Duration accessTokenTtl,
        @NotNull @DefaultValue("true") boolean cookieSecure,
        @NotNull @DefaultValue("false") boolean trustForwardedFor) {

    /** HS256 要求 ≥32 字节密钥；供 Provider 在构造期校验。 */
    public byte[] secretBytes() {
        return jwtSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
