package com.xyzw.helper.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@Validated
@ConfigurationProperties("xyzw.auth.session")
public record RefreshSessionProperties(
        @NotNull @DefaultValue("7d") Duration slidingTtl,
        @NotNull @DefaultValue("30d") Duration absoluteTtl) {

    @AssertTrue(message = "会话 TTL 必须至少为 1 毫秒，且绝对期限不得短于滑动期限")
    public boolean isTtlOrderValid() {
        return slidingTtl != null && absoluteTtl != null && slidingTtl.toMillis() > 0
                && absoluteTtl.toMillis() >= slidingTtl.toMillis();
    }
}
