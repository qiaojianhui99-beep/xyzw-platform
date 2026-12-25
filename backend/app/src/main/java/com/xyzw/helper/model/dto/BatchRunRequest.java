package com.xyzw.helper.model.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 单次执行仅接收内置动作和参数，不能指定任意步骤类型、命令或重复次数。 */
public record BatchRunRequest(
        @NotNull UUID requestId,
        @NotEmpty @Size(max = 100) List<@NotNull UUID> targetTokenIds,
        @NotEmpty @Size(max = 50) List<@NotNull @Valid Action> actions) {

    public record Action(@NotBlank String action, @NotNull Map<String, Object> params) {
    }
}
