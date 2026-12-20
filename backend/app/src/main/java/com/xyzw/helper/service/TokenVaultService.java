package com.xyzw.helper.service;

import com.xyzw.helper.common.ErrorCode;
import com.xyzw.helper.exception.BusinessException;
import com.xyzw.helper.exception.ThrowUtils;
import com.xyzw.helper.mapper.GameRoleMapper;
import com.xyzw.helper.mapper.GameTokenMapper;
import com.xyzw.helper.mapper.TokenGroupMapper;
import com.xyzw.helper.mapper.TokenGroupMemberMapper;
import com.xyzw.helper.model.dto.TokenGroupCreateRequest;
import com.xyzw.helper.model.dto.TokenGroupView;
import com.xyzw.helper.model.dto.TokenImportEntry;
import com.xyzw.helper.model.dto.TokenImportPreviewResult;
import com.xyzw.helper.model.dto.TokenImportRequest;
import com.xyzw.helper.model.dto.TokenRevealView;
import com.xyzw.helper.model.dto.TokenSummaryView;
import com.xyzw.helper.model.dto.TokenUpdateRequest;
import com.xyzw.helper.model.entity.GameTokenEntity;
import com.xyzw.helper.model.entity.TokenGroupEntity;
import com.xyzw.helper.model.entity.TokenGroupMemberEntity;
import com.xyzw.helper.security.TokenCipher;
import com.xyzw.helper.security.TokenRevealRateLimiter;
import com.xyzw.helper.support.AuditRecorder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.xyzw.helper.support.ConstraintViolations.isConstraint;

/**
 * Token 保险箱业务（Phase 3 T3）。
 * 安全基线：所有读写都带 userId 归属过滤；掩码列表显式列投影；credential 明文仅存在于
 * 导入入参、reveal 与加密/解密瞬间；列表、审计与日志绝不出现明文或指纹之外的敏感字段。
 */
@Service
public class TokenVaultService {

    public static final String CREDENTIAL_FIELD = "credential";
    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_EXPIRED = "EXPIRED";
    private static final String STATUS_REVOKED = "REVOKED";
    private static final String UK_TOKEN_USER_FINGERPRINT = "uk_game_tokens_user_fingerprint";
    private static final String UK_TOKEN_GROUPS = "uk_token_groups";

    private final GameTokenMapper tokenMapper;
    private final TokenGroupMapper groupMapper;
    private final TokenGroupMemberMapper memberMapper;
    private final GameRoleMapper gameRoleMapper;
    private final TokenCipher tokenCipher;
    private final TokenRevealRateLimiter revealRateLimiter;
    private final AuditRecorder auditRecorder;

    public TokenVaultService(GameTokenMapper tokenMapper, TokenGroupMapper groupMapper,
                             TokenGroupMemberMapper memberMapper, GameRoleMapper gameRoleMapper,
                             TokenCipher tokenCipher, TokenRevealRateLimiter revealRateLimiter,
                             AuditRecorder auditRecorder) {
        this.tokenMapper = tokenMapper;
        this.groupMapper = groupMapper;
        this.memberMapper = memberMapper;
        this.gameRoleMapper = gameRoleMapper;
        this.tokenCipher = tokenCipher;
        this.revealRateLimiter = revealRateLimiter;
        this.auditRecorder = auditRecorder;
    }

    /** 掩码列表：只查非敏感列，已软删（REVOKED）记录不返回。 */
    public List<TokenSummaryView> list(UUID userId) {
        return tokenMapper.findSummariesByUser(userId).stream().map(TokenVaultService::toSummary).toList();
    }

    /** 导入预览：只计算指纹/掩码与判重结果（含本次提交内重复），不写库。 */
    public TokenImportPreviewResult preview(UUID userId, TokenImportRequest request) {
        Set<String> seen = new HashSet<>();
        List<TokenImportPreviewResult.PreviewItem> items = new ArrayList<>();
        int index = 0;
        for (TokenImportEntry entry : request.entries()) {
            String fingerprint = fingerprint(entry.credential());
            boolean duplicate = !seen.add(fingerprint)
                    || tokenMapper.countByUserAndFingerprint(userId, fingerprint) > 0;
            items.add(new TokenImportPreviewResult.PreviewItem(index++, entry.platform(),
                    entry.accountName(), mask(entry.credential()), duplicate));
        }
        return new TokenImportPreviewResult(items.size(), items);
    }

    /** 导入确认：指纹判重 → 应用生成 UUID → TokenCipher 加密 → 入库 → 审计；任一重复使整批回滚。 */
    @Transactional
    public List<TokenSummaryView> confirmImport(UUID userId, TokenImportRequest request) {
        return confirmImportEntries(userId, request.entries(), null);
    }

    /** 供微信扫码等内部渠道复用同一加密/判重/审计管道入库。 */
    @Transactional
    public List<TokenSummaryView> confirmImportEntries(UUID userId, List<TokenImportEntry> entries, String source) {
        List<GameTokenEntity> inserted = new ArrayList<>();
        for (TokenImportEntry entry : entries) {
            String fingerprint = fingerprint(entry.credential());
            ThrowUtils.throwIf(tokenMapper.countByUserAndFingerprint(userId, fingerprint) > 0,
                    ErrorCode.TOKEN_DUPLICATE);
            UUID tokenId = UUID.randomUUID();
            byte[] encrypted = tokenCipher.encrypt(userId, tokenId, CREDENTIAL_FIELD,
                    entry.credential().getBytes(StandardCharsets.UTF_8));
            GameTokenEntity token = new GameTokenEntity();
            token.setId(tokenId);
            token.setUserId(userId);
            token.setPlatform(entry.platform());
            token.setAccountName(entry.accountName());
            token.setCredential(encrypted);
            token.setCredentialFingerprint(fingerprint);
            token.setMaskedHint(mask(entry.credential()));
            token.setStatus(STATUS_ACTIVE);
            try {
                tokenMapper.insertSelective(token);
            } catch (DataIntegrityViolationException e) {
                if (isConstraint(e, UK_TOKEN_USER_FINGERPRINT)) {
                    throw new BusinessException(ErrorCode.TOKEN_DUPLICATE);
                }
                throw e;
            }
            inserted.add(token);
        }
        Map<String, Object> auditDetail = new LinkedHashMap<>();
        auditDetail.put("count", inserted.size());
        if (source != null && !source.isBlank()) {
            auditDetail.put("source", source);
        }
        auditRecorder.record(userId, "TOKEN_IMPORT", "game_token", null, auditDetail);
        return inserted.stream().map(TokenVaultService::toSummary).toList();
    }

    /** 扫码续期前置校验：目标 Token 必须属于当前用户、状态 EXPIRED，且绑定角色匹配。 */
    public void validateRenewalTarget(UUID userId, UUID tokenId, String roleKey, String server) {
        GameTokenEntity token = tokenMapper.findOwnedMetaById(tokenId, userId);
        ThrowUtils.throwIf(token == null, ErrorCode.TOKEN_NOT_FOUND);
        ThrowUtils.throwIf(!STATUS_EXPIRED.equals(token.getStatus()), ErrorCode.TOKEN_RENEWAL_NOT_ALLOWED);
        boolean roleMatches = gameRoleMapper.findOwnedByTokenId(tokenId, userId).stream()
                .anyMatch(role -> Objects.equals(roleKey, role.getRoleKey())
                        && Objects.equals(server, role.getServer()));
        ThrowUtils.throwIf(!roleMatches, ErrorCode.VALIDATION_FAILED,
                "续期角色与目标 Token 绑定角色不一致");
    }

    /** 微信扫码原地续期：条件更新原 Token，保留 ID/分组/计划绑定，并在同一事务内审计。 */
    @Transactional
    public TokenSummaryView rotateExpiredCredential(UUID userId, UUID tokenId, String credential,
                                                    String roleKey, String server) {
        validateRenewalTarget(userId, tokenId, roleKey, server);
        GameTokenEntity existing = tokenMapper.findOwnedById(tokenId, userId);
        ThrowUtils.throwIf(existing == null, ErrorCode.TOKEN_NOT_FOUND);
        ThrowUtils.throwIf(!STATUS_EXPIRED.equals(existing.getStatus()), ErrorCode.TOKEN_RENEWAL_NOT_ALLOWED);

        String fingerprint = fingerprint(credential);
        if (!fingerprint.equals(existing.getCredentialFingerprint())) {
            ThrowUtils.throwIf(tokenMapper.countByUserAndFingerprint(userId, fingerprint) > 0,
                    ErrorCode.TOKEN_DUPLICATE);
        }
        byte[] encrypted = tokenCipher.encrypt(userId, tokenId, CREDENTIAL_FIELD,
                credential.getBytes(StandardCharsets.UTF_8));
        String maskedHint = mask(credential);
        int updated;
        try {
            updated = tokenMapper.rotateExpiredCredential(tokenId, userId, encrypted, fingerprint, maskedHint);
        } catch (DataIntegrityViolationException e) {
            if (isConstraint(e, UK_TOKEN_USER_FINGERPRINT)) {
                throw new BusinessException(ErrorCode.TOKEN_DUPLICATE);
            }
            throw e;
        }
        ThrowUtils.throwIf(updated != 1, ErrorCode.TOKEN_RENEWAL_NOT_ALLOWED);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("source", "wechat_qr");
        detail.put("previousStatus", STATUS_EXPIRED);
        detail.put("newStatus", STATUS_ACTIVE);
        detail.put("roleKey", roleKey);
        detail.put("server", server);
        auditRecorder.record(userId, "TOKEN_CREDENTIAL_ROTATED", "game_token", tokenId.toString(), detail);
        return new TokenSummaryView(tokenId, existing.getPlatform(), existing.getAccountName(),
                maskedHint, STATUS_ACTIVE, existing.getLastUsedAt());
    }

    /** 明文揭示：归属过滤 → 独立限流 → 解密 → 更新 last_used_at → 强制审计（同一事务，审计失败不返回明文）。 */
    @Transactional
    public TokenRevealView reveal(UUID userId, UUID tokenId) {
        GameTokenEntity token = tokenMapper.findActiveOwnedById(tokenId, userId);
        ThrowUtils.throwIf(token == null, ErrorCode.TOKEN_NOT_FOUND);
        var decision = revealRateLimiter.acquire(userId);
        if (!decision.allowed()) {
            throw new BusinessException(ErrorCode.TOKEN_REVEAL_RATE_LIMITED,
                    ErrorCode.TOKEN_REVEAL_RATE_LIMITED.getMessage(), decision.retryAfterSeconds());
        }
        byte[] plaintext;
        try {
            plaintext = tokenCipher.decrypt(userId, tokenId, CREDENTIAL_FIELD, token.getCredential());
        } catch (TokenCipher.TokenDecryptionException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "凭据解密失败");
        }
        tokenMapper.touchLastUsed(tokenId, userId);
        auditRecorder.record(userId, "TOKEN_REVEAL", "game_token", tokenId.toString(),
                Map.of("platform", token.getPlatform()));
        return new TokenRevealView(token.getId(), token.getPlatform(), token.getAccountName(),
                new String(plaintext, StandardCharsets.UTF_8));
    }

    /** 更新：仅更新归属当前用户的 ACTIVE 记录；credential 非空时重新加密并判重。 */
    @Transactional
    public TokenSummaryView update(UUID userId, UUID tokenId, TokenUpdateRequest request) {
        GameTokenEntity existing = tokenMapper.findActiveOwnedById(tokenId, userId);
        ThrowUtils.throwIf(existing == null, ErrorCode.TOKEN_NOT_FOUND);

        String maskedHint = existing.getMaskedHint();
        if (request.credential() != null) {
            String fingerprint = fingerprint(request.credential());
            maskedHint = mask(request.credential());
            if (!fingerprint.equals(existing.getCredentialFingerprint())) {
                ThrowUtils.throwIf(tokenMapper.countByUserAndFingerprint(userId, fingerprint) > 0,
                        ErrorCode.TOKEN_DUPLICATE);
                byte[] encrypted = tokenCipher.encrypt(userId, tokenId, CREDENTIAL_FIELD,
                        request.credential().getBytes(StandardCharsets.UTF_8));
                int updated;
                try {
                    updated = tokenMapper.updateWithCredential(tokenId, userId, request.platform(),
                            request.accountName(), encrypted, fingerprint, maskedHint);
                } catch (DataIntegrityViolationException e) {
                    if (isConstraint(e, UK_TOKEN_USER_FINGERPRINT)) {
                        throw new BusinessException(ErrorCode.TOKEN_DUPLICATE);
                    }
                    throw e;
                }
                ThrowUtils.throwIf(updated == 0, ErrorCode.TOKEN_NOT_FOUND);
                return new TokenSummaryView(tokenId, request.platform(), request.accountName(),
                        maskedHint, STATUS_ACTIVE, existing.getLastUsedAt());
            }
        }
        ThrowUtils.throwIf(tokenMapper.updateProfile(tokenId, userId,
                request.platform(), request.accountName()) == 0, ErrorCode.TOKEN_NOT_FOUND);
        return new TokenSummaryView(tokenId, request.platform(), request.accountName(),
                maskedHint, STATUS_ACTIVE, existing.getLastUsedAt());
    }

    /** 软删除：status=REVOKED，审计记录 TOKEN_DELETE；对已删除/不存在/他人资源统一 404。 */
    @Transactional
    public void delete(UUID userId, UUID tokenId) {
        GameTokenEntity token = tokenMapper.findOwnedById(tokenId, userId);
        ThrowUtils.throwIf(token == null || STATUS_REVOKED.equals(token.getStatus()),
                ErrorCode.TOKEN_NOT_FOUND);
        ThrowUtils.throwIf(tokenMapper.revoke(tokenId, userId) == 0, ErrorCode.TOKEN_NOT_FOUND);
        auditRecorder.record(userId, "TOKEN_DELETE", "game_token", tokenId.toString(),
                Map.of("platform", token.getPlatform()));
    }

    public List<TokenGroupView> listGroups(UUID userId) {
        List<TokenGroupEntity> groups = groupMapper.findByUserId(userId);
        Map<UUID, List<UUID>> membersByGroup = memberMapper.findByUser(userId).stream()
                .collect(Collectors.groupingBy(TokenGroupMemberEntity::getGroupId,
                        LinkedHashMap::new,
                        Collectors.mapping(TokenGroupMemberEntity::getTokenId, Collectors.toList())));
        return groups.stream().map(g -> new TokenGroupView(g.getId(), g.getName(),
                membersByGroup.getOrDefault(g.getId(), List.of()))).toList();
    }

    @Transactional
    public TokenGroupView createGroup(UUID userId, TokenGroupCreateRequest request) {
        TokenGroupEntity group = new TokenGroupEntity();
        group.setId(UUID.randomUUID());
        group.setUserId(userId);
        group.setName(request.name().trim());
        try {
            groupMapper.insertSelective(group);
        } catch (DataIntegrityViolationException e) {
            if (isConstraint(e, UK_TOKEN_GROUPS)) {
                throw new BusinessException(ErrorCode.TOKEN_GROUP_NAME_TAKEN);
            }
            throw e;
        }
        return new TokenGroupView(group.getId(), group.getName(), List.of());
    }

    @Transactional
    public void deleteGroup(UUID userId, UUID groupId) {
        ThrowUtils.throwIf(groupMapper.deleteOwned(groupId, userId) == 0,
                ErrorCode.TOKEN_GROUP_NOT_FOUND);
    }

    /** 加入分组：分组不存在/非本人 → 404；token 存在但属于他人 → 403 FORBIDDEN_OWNER；同一成员幂等。 */
    @Transactional
    public void addGroupMember(UUID userId, UUID groupId, UUID tokenId) {
        ThrowUtils.throwIf(groupMapper.findOwnedById(groupId, userId) == null,
                ErrorCode.TOKEN_GROUP_NOT_FOUND);
        GameTokenEntity ownedToken = tokenMapper.findOwnedById(tokenId, userId);
        if (ownedToken == null) {
            GameTokenEntity owner = tokenMapper.findOwnerById(tokenId);
            ThrowUtils.throwIf(owner != null, ErrorCode.FORBIDDEN_OWNER);
            throw new BusinessException(ErrorCode.TOKEN_NOT_FOUND);
        }
        ThrowUtils.throwIf(!STATUS_ACTIVE.equals(ownedToken.getStatus()), ErrorCode.TOKEN_NOT_FOUND);
        memberMapper.insertMemberIfAbsent(groupId, tokenId, userId);
    }

    public void removeGroupMember(UUID userId, UUID groupId, UUID tokenId) {
        ThrowUtils.throwIf(groupMapper.findOwnedById(groupId, userId) == null,
                ErrorCode.TOKEN_GROUP_NOT_FOUND);
        memberMapper.deleteMember(groupId, tokenId, userId);
    }

    private static TokenSummaryView toSummary(GameTokenEntity token) {
        return new TokenSummaryView(token.getId(), token.getPlatform(), token.getAccountName(),
                token.getMaskedHint(), token.getStatus(), token.getLastUsedAt());
    }

    /** SHA-256 十六进制小写，仅用于重复导入判重。 */
    static String fingerprint(String credential) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(credential.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** 掩码摘要：长度 >6 保留前 3 与后 3，否则全掩码；永不超过 32 字符。 */
    static String mask(String credential) {
        int length = credential.length();
        if (length <= 6) {
            return "****";
        }
        return credential.substring(0, 3) + "****" + credential.substring(length - 3);
    }
}
