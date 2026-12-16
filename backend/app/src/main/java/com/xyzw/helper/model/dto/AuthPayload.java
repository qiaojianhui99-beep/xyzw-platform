package com.xyzw.helper.model.dto;

/** 登录/刷新响应载荷（§3.2）：前端据此 setAuth；Refresh Token 只经 HttpOnly Cookie 下发。 */
public record AuthPayload(String accessToken, long expiresIn, UserView user) {}
