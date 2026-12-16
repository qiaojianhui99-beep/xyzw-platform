package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.mapper.GameRoleMapper;
import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.model.dto.GameRoleRequest;
import com.xyzw.helper.model.dto.GameRoleView;
import com.xyzw.helper.model.entity.GameRoleEntity;
import com.xyzw.helper.model.entity.GameTokenEntity;
import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * 游戏角色 CRUD（Phase 3 T5）：先校验 token 归属当前用户（不存在或他人 → 404 TOKEN_NOT_FOUND），
 * 角色读写一律限定在 (roleId, tokenId) 内；不返回、不接收 userId。
 */
@Service
public class GameRoleService {

    private static final String UK_GAME_ROLES = "uk_game_roles";
    private static final String STATUS_ACTIVE = "ACTIVE";

    private final GameTokenMapper tokenMapper;
    private final GameRoleMapper roleMapper;

    public GameRoleService(GameTokenMapper tokenMapper, GameRoleMapper roleMapper) {
        this.tokenMapper = tokenMapper;
        this.roleMapper = roleMapper;
    }

    public List<GameRoleView> list(UUID userId, UUID tokenId) {
        requireActiveOwnedToken(userId, tokenId);
        return roleMapper.findOwnedByTokenId(tokenId, userId).stream()
                .map(GameRoleService::toView).toList();
    }

    @Transactional
    public GameRoleView create(UUID userId, UUID tokenId, GameRoleRequest request) {
        requireActiveOwnedToken(userId, tokenId);
        GameRoleEntity role = new GameRoleEntity();
        role.setId(UUID.randomUUID());
        role.setTokenId(tokenId);
        role.setRoleKey(request.roleKey());
        role.setNickname(request.nickname());
        role.setServer(request.server());
        try {
            roleMapper.insertSelective(role);
        } catch (DataIntegrityViolationException e) {
            if (isConstraint(e, UK_GAME_ROLES)) {
                throw new BusinessException(ErrorCode.GAME_ROLE_DUPLICATE);
            }
            throw e;
        }
        return toView(role);
    }

    @Transactional
    public GameRoleView update(UUID userId, UUID tokenId, UUID roleId, GameRoleRequest request) {
        requireActiveOwnedToken(userId, tokenId);
        ThrowUtils.throwIf(roleMapper.findInToken(roleId, tokenId) == null,
                ErrorCode.GAME_ROLE_NOT_FOUND);
        try {
            roleMapper.updateRole(roleId, tokenId, request.roleKey(), request.nickname(), request.server());
        } catch (DataIntegrityViolationException e) {
            if (isConstraint(e, UK_GAME_ROLES)) {
                throw new BusinessException(ErrorCode.GAME_ROLE_DUPLICATE);
            }
            throw e;
        }
        return new GameRoleView(roleId, tokenId, request.roleKey(), request.nickname(), request.server());
    }

    @Transactional
    public void delete(UUID userId, UUID tokenId, UUID roleId) {
        requireActiveOwnedToken(userId, tokenId);
        ThrowUtils.throwIf(roleMapper.deleteRole(roleId, tokenId) == 0,
                ErrorCode.GAME_ROLE_NOT_FOUND);
    }

    private void requireActiveOwnedToken(UUID userId, UUID tokenId) {
        GameTokenEntity token = tokenMapper.findOwnedMetaById(tokenId, userId);
        ThrowUtils.throwIf(token == null || !STATUS_ACTIVE.equals(token.getStatus()),
                ErrorCode.TOKEN_NOT_FOUND);
    }

    private static GameRoleView toView(GameRoleEntity role) {
        return new GameRoleView(role.getId(), role.getTokenId(), role.getRoleKey(),
                role.getNickname(), role.getServer());
    }

    private static boolean isConstraint(Throwable exception, String constraintName) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException pg && pg.getServerErrorMessage() != null
                    && constraintName.equals(pg.getServerErrorMessage().getConstraint())) {
                return true;
            }
        }
        return false;
    }
}
