package com.xyzw.helper.controller;

import com.xyzw.helper.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 元信息接口：冒烟联调探针。 */
@RestController
@RequestMapping("/api/v1/meta")
@Tag(name = "meta", description = "元信息")
public class MetaController {

    @GetMapping("/health")
    @Operation(summary = "脚手架健康探针")
    public ApiResponse<String> health() {
        return ApiResponse.ok("UP");
    }
}
