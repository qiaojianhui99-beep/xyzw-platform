package com.xyzw.helper.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/** 任务模板创建/更新请求；config 省略时存为 {}。 */
public record TaskTemplateRequest(
        @NotBlank @Size(max = 128, message = "模板名称最长 128 字符") String name,
        @NotBlank @Size(max = 32, message = "任务类型最长 32 字符") String kind,
        JsonNode config) {
}
