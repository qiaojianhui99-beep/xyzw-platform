package com.xyzw.helper.model.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record TokenImportRequest(
        @NotEmpty(message = "导入列表不能为空")
        @Size(max = 100, message = "单次最多导入 100 条")
        List<@Valid TokenImportEntry> entries) {
}
