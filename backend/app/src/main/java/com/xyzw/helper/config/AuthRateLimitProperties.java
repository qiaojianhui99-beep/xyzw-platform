package com.xyzw.helper.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties("xyzw.auth.rate-limit")
public record AuthRateLimitProperties(
        @Min(1) @DefaultValue("5") int loginUserMax,
        @Min(1) @DefaultValue("20") int loginIpMax,
        @Min(1) @DefaultValue("10") int registerIpMax,
        @Min(1) @DefaultValue("15") int loginWindowMinutes,
        @Min(1) @DefaultValue("60") int registerWindowMinutes) {

    public Duration loginWindow() {
        return Duration.ofMinutes(loginWindowMinutes);
    }

    public Duration registerWindow() {
        return Duration.ofMinutes(registerWindowMinutes);
    }
}
