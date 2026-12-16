package com.xyzw.helper.model.dto;

import java.util.List;

/** 用户视图（§3.2/3.7）：不含任何凭证字段。 */
public record UserView(String userId, String username, String displayName, List<String> roles) {}
