package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TokenGroupCreateRequest(
        @NotBlank @Size(max = 64, message = "分组名最长 64 字符") String name) {
}
