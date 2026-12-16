package com.xyzw.helper.security;

import java.util.List;
import java.util.UUID;

/** 认证后的请求主体：字段全部来自验签后的 Token 与 DB 回源校验结果。 */
public record AuthPrincipal(UUID userId, String sid, List<String> roles) {}
