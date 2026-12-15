package com.xyzw.helper.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI/Knife4j 配置：全局 Bearer 调试。 */
@Configuration
public class Knife4jConfig {

    @Bean
    public OpenAPI xyzwOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("xyzw-helper API")
                        .description("xyzw-helper-v2 控制面 API（/api/v1）")
                        .version("v1"))
                .components(new Components().addSecuritySchemes("bearer-jwt",
                        new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearer-jwt"));
    }
}
