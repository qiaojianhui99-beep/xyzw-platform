package com.xyzw.helper.model.dto;

import java.util.List;

/** 注册响应（§3.1）：不发 Token，引导用户登录。 */
public record RegisterResult(String userId, String username, List<String> roles) {}
