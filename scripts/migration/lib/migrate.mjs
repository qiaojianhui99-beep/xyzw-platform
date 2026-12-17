import fs from 'node:fs/promises';
import { normalizeSnapshot } from './normalize.mjs';

const MAX_BATCH = 100;
const MAX_VERIFY_SAMPLES = 3;
const SENSITIVE_SUBSTRINGS = ['token', 'password', 'secret', 'credential'];
const LEGACY_SENSITIVE_EXACT = new Set(['apiKey', 'registeredUsers', 'user', 'userId']);
const LOCAL_ONLY_EXACT = new Set([
  'activeConnections',
  'xyzw_chat_msg_list',
  'test',
  '__storageLastWriteAt',
  'bin_file_list',
  'current_bin_id',
  'selectedRole',
  'selectedRoleInfo',
]);
const LOCAL_ONLY_PREFIXES = ['bin_data_', 'ws_connection_', 'daily-settings:', 'multi-game:'];
const STORAGE_KEY_PATTERN = /^[A-Za-z0-9_.:-]{1,128}$/;

function isSensitiveStorageKey(key) {
  return LEGACY_SENSITIVE_EXACT.has(key)
    || SENSITIVE_SUBSTRINGS.some((part) => key.toLowerCase().includes(part));
}

function isLocalOnlyStorageKey(key) {
  return LOCAL_ONLY_EXACT.has(key)
    || LOCAL_ONLY_PREFIXES.some((prefix) => key.startsWith(prefix));
}

export function maskCredential(credential) {
  if (credential.length <= 6) {
    return '****';
  }
  return `${credential.slice(0, 3)}****${credential.slice(-3)}`;
}

function apiErrorCode(res) {
  const code = res?.json?.code;
  return typeof code === 'string' && code ? code : `HTTP_${res?.status ?? 0}`;
}

function countOutcome(entries, outcome) {
  return entries.filter((entry) => entry.outcome === outcome).length;
}

function requireReconciled(label, oldCount, sum) {
  if (oldCount !== sum) {
    throw new Error(`reconciliation failed for ${label}: old=${oldCount} accounted=${sum}`);
  }
}

/**
 * 执行迁移：preview → confirm 回调 → 内存内转成 confirm 请求体 → 导入 → 可选 reveal 抽样对拍 → 对账报告。
 * 红线：凭据只保存在内存与请求体中，不写日志、不写临时文件；报告写入前执行密钥扫描。
 */
export async function runMigration(options) {
  const {
    baseUrl,
    accessToken,
    confirm,
    verifySamples = MAX_VERIFY_SAMPLES,
    reportPath,
    snapshotPath,
  } = options;
  if (!baseUrl || !accessToken) {
    throw new Error('baseUrl and accessToken are required');
  }
  const snapshot = options.snapshot
    ?? JSON.parse(await fs.readFile(snapshotPath, 'utf8'));
  const normalized = normalizeSnapshot(snapshot);
  const root = baseUrl.replace(/\/+$/, '');
  const secretValues = new Set([accessToken]);

  async function api(method, path, { body, headers } = {}) {
    try {
      const response = await fetch(`${root}${path}`, {
        method,
        headers: {
          Authorization: `Bearer ${accessToken}`,
          ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
          ...headers,
        },
        body: body !== undefined ? JSON.stringify(body) : undefined,
      });
      let json = null;
      try {
        json = await response.json();
      } catch {
        json = null;
      }
      return { status: response.status, json };
    } catch {
      return { status: 0, json: null };
    }
  }

  // ---------- tokens: validate + preview ----------
  const tokenEntries = [];
  const preparedTokens = [];
  normalized.tokens.forEach((raw, index) => {
    const item = raw && typeof raw === 'object' ? raw : {};
    const oldId = typeof item.id === 'string' && item.id ? item.id : `legacy-token-${index}`;
    const credential = typeof item.token === 'string' ? item.token : '';
    const name = typeof item.name === 'string' ? item.name.trim() : '';
    const platform = typeof item.platform === 'string' && item.platform.trim()
      ? item.platform.trim() : 'wechat';
    if (credential) {
      secretValues.add(credential);
    }
    if (!credential) {
      tokenEntries.push({ oldId, outcome: 'skipped', reason: 'missing_credential' });
      return;
    }
    if (!name) {
      tokenEntries.push({ oldId, outcome: 'skipped', reason: 'missing_name' });
      return;
    }
    if (credential.length > 2048) {
      tokenEntries.push({ oldId, outcome: 'skipped', reason: 'credential_too_long' });
      return;
    }
    if (name.length > 128) {
      tokenEntries.push({ oldId, outcome: 'skipped', reason: 'account_name_too_long' });
      return;
    }
    if (platform.length > 32) {
      tokenEntries.push({ oldId, outcome: 'skipped', reason: 'platform_too_long' });
      return;
    }
    preparedTokens.push({ oldId, platform, accountName: name, credential });
  });

  const confirmCandidates = [];
  for (let start = 0; start < preparedTokens.length; start += MAX_BATCH) {
    const batch = preparedTokens.slice(start, start + MAX_BATCH);
    const res = await api('POST', '/api/v1/game-tokens/import/preview', {
      body: {
        entries: batch.map((entry) => ({
          platform: entry.platform,
          accountName: entry.accountName,
          credential: entry.credential,
        })),
      },
    });
    const items = res.status === 200 && Array.isArray(res.json?.data?.items)
      ? res.json.data.items : null;
    if (!items) {
      const code = apiErrorCode(res);
      batch.forEach((entry) => tokenEntries.push({
        oldId: entry.oldId, outcome: 'failed', reason: `preview_${code}`,
      }));
      continue;
    }
    batch.forEach((entry, index) => {
      const item = items[index];
      if (!item) {
        tokenEntries.push({ oldId: entry.oldId, outcome: 'failed', reason: 'preview_item_missing' });
        return;
      }
      const maskedHint = typeof item.maskedHint === 'string'
        ? item.maskedHint : maskCredential(entry.credential);
      if (item.duplicate) {
        tokenEntries.push({
          oldId: entry.oldId, outcome: 'duplicate', reason: 'duplicate_on_server',
          maskedHint,
        });
      } else {
        confirmCandidates.push({ ...entry, maskedHint });
      }
    });
  }

  const previewSummary = {
    total: normalized.tokens.length,
    ready: confirmCandidates.length,
    duplicate: countOutcome(tokenEntries, 'duplicate'),
    skipped: countOutcome(tokenEntries, 'skipped'),
    failed: countOutcome(tokenEntries, 'failed'),
  };
  const proceed = typeof confirm === 'function' ? await confirm(previewSummary) : false;
  const cancelled = !proceed;

  const tokenIdByOldId = new Map();
  if (cancelled) {
    for (const entry of confirmCandidates) {
      tokenEntries.push({
        oldId: entry.oldId, outcome: 'skipped', reason: 'not_confirmed',
        maskedHint: entry.maskedHint,
      });
    }
  } else {
    for (let start = 0; start < confirmCandidates.length; start += MAX_BATCH) {
      const batch = confirmCandidates.slice(start, start + MAX_BATCH);
      const res = await api('POST', '/api/v1/game-tokens/import/confirm', {
        body: {
          entries: batch.map((entry) => ({
            platform: entry.platform,
            accountName: entry.accountName,
            credential: entry.credential,
          })),
        },
      });
      const imported = res.status === 200 && Array.isArray(res.json?.data)
        ? res.json.data : null;
      if (!imported) {
        const code = apiErrorCode(res);
        batch.forEach((entry) => tokenEntries.push({
          oldId: entry.oldId, outcome: 'failed', reason: `confirm_${code}`,
          maskedHint: entry.maskedHint,
        }));
        continue;
      }
      batch.forEach((entry, index) => {
        const dto = imported[index];
        if (!dto || typeof dto.id !== 'string') {
          tokenEntries.push({
            oldId: entry.oldId, outcome: 'failed', reason: 'confirm_item_missing',
            maskedHint: entry.maskedHint,
          });
          return;
        }
        tokenIdByOldId.set(entry.oldId, dto.id);
        tokenEntries.push({
          oldId: entry.oldId, newId: dto.id, outcome: 'imported',
          maskedHint: entry.maskedHint,
        });
      });
    }
  }

  // ---------- token groups ----------
  const groupEntries = [];
  const groupIdByName = new Map();
  if (cancelled) {
    (normalized.tokenGroups ?? []).forEach((raw, index) => {
      const oldId = typeof raw?.id === 'string' && raw.id ? raw.id : `legacy-group-${index}`;
      groupEntries.push({ oldId, outcome: 'skipped', reason: 'not_confirmed' });
    });
  } else if ((normalized.tokenGroups ?? []).length > 0) {
    const existingGroupsRes = await api('GET', '/api/v1/game-tokens/groups');
    if (existingGroupsRes.status === 200 && Array.isArray(existingGroupsRes.json?.data)) {
      for (const group of existingGroupsRes.json.data) {
        if (group && typeof group.id === 'string' && typeof group.name === 'string') {
          groupIdByName.set(group.name, group.id);
        }
      }
    }
    for (const [index, raw] of normalized.tokenGroups.entries()) {
      const group = raw && typeof raw === 'object' ? raw : {};
      const oldId = typeof group.id === 'string' && group.id ? group.id : `legacy-group-${index}`;
      const name = typeof group.name === 'string' ? group.name.trim() : '';
      if (!name || name.length > 64) {
        groupEntries.push({ oldId, outcome: 'skipped', reason: !name ? 'missing_name' : 'name_too_long' });
        continue;
      }
      let newGroupId = groupIdByName.get(name);
      let createdNow = false;
      if (!newGroupId) {
        const createRes = await api('POST', '/api/v1/game-tokens/groups', { body: { name } });
        if (createRes.status === 200 && typeof createRes.json?.data?.id === 'string') {
          newGroupId = createRes.json.data.id;
          groupIdByName.set(name, newGroupId);
          createdNow = true;
        } else {
          groupEntries.push({ oldId, outcome: 'failed', reason: apiErrorCode(createRes) });
          continue;
        }
      }
      const rawMemberIds = Array.isArray(group.tokenIds) ? group.tokenIds : [];
      let membersAdded = 0;
      let memberFailure = null;
      for (const oldTokenId of new Set(rawMemberIds.map((id) => String(id)))) {
        const mappedTokenId = tokenIdByOldId.get(oldTokenId);
        if (!mappedTokenId) {
          continue;
        }
        const addRes = await api('POST', `/api/v1/game-tokens/groups/${encodeURIComponent(newGroupId)}/members`, {
          body: { tokenId: mappedTokenId },
        });
        if (addRes.status !== 200) {
          memberFailure = apiErrorCode(addRes);
          break;
        }
        membersAdded += 1;
      }
      if (memberFailure) {
        groupEntries.push({ oldId, newId: newGroupId, outcome: 'failed', reason: memberFailure, membersAdded });
      } else {
        groupEntries.push({
          oldId, newId: newGroupId, outcome: createdNow ? 'created' : 'skipped',
          ...(createdNow ? {} : { reason: 'already_exists' }),
          membersAdded,
        });
      }
    }
  }

  // ---------- templates ----------
  const templateEntries = [];
  const templateByKey = new Map();
  const templateIdByKind = new Map();
  const templateKey = (name, kind) => `${name}\u0000${kind}`;
  let autoCreatedTemplates = 0;

  if (!cancelled) {
    const listRes = await api('GET', '/api/v1/task-templates');
    if (listRes.status === 200 && Array.isArray(listRes.json?.data)) {
      for (const tpl of listRes.json.data) {
        if (tpl && typeof tpl.id === 'string' && typeof tpl.name === 'string'
          && typeof tpl.kind === 'string') {
          templateByKey.set(templateKey(tpl.name, tpl.kind), tpl.id);
          if (!templateIdByKind.has(tpl.kind)) {
            templateIdByKind.set(tpl.kind, tpl.id);
          }
        }
      }
    }
    for (const [index, raw] of normalized.templates.entries()) {
      const tpl = raw && typeof raw === 'object' ? raw : {};
      const oldId = typeof tpl.id === 'string' && tpl.id ? tpl.id : `legacy-template-${index}`;
      const name = typeof tpl.name === 'string' ? tpl.name.trim() : '';
      const kind = typeof tpl.kind === 'string' ? tpl.kind.trim() : '';
      const config = tpl.config && typeof tpl.config === 'object' ? tpl.config : {};
      if (!name || !kind) {
        templateEntries.push({ oldId, outcome: 'skipped', reason: 'missing_name_or_kind' });
        continue;
      }
      if (name.length > 128 || kind.length > 32) {
        templateEntries.push({ oldId, outcome: 'skipped', reason: 'field_too_long' });
        continue;
      }
      const key = templateKey(name, kind);
      if (templateByKey.has(key)) {
        const existingId = templateByKey.get(key);
        templateEntries.push({ oldId, newId: existingId, outcome: 'skipped', reason: 'already_exists' });
        templateIdByKind.set(kind, existingId);
        continue;
      }
      const res = await api('POST', '/api/v1/task-templates', { body: { name, kind, config } });
      if (res.status === 200 && typeof res.json?.data?.id === 'string') {
        const id = res.json.data.id;
        templateByKey.set(key, id);
        templateIdByKind.set(kind, id);
        templateEntries.push({ oldId, newId: id, outcome: 'created' });
      } else {
        templateEntries.push({ oldId, outcome: 'failed', reason: apiErrorCode(res) });
      }
    }
  } else {
    normalized.templates.forEach((raw, index) => {
      const oldId = typeof raw?.id === 'string' && raw.id ? raw.id : `legacy-template-${index}`;
      templateEntries.push({ oldId, outcome: 'skipped', reason: 'not_confirmed' });
    });
  }

  async function ensureLegacyTemplate(kind) {
    if (templateIdByKind.has(kind)) {
      return templateIdByKind.get(kind);
    }
    const name = `legacy:${kind}`;
    const key = templateKey(name, kind);
    if (templateByKey.has(key)) {
      templateIdByKind.set(kind, templateByKey.get(key));
      return templateByKey.get(key);
    }
    const res = await api('POST', '/api/v1/task-templates', { body: { name, kind, config: {} } });
    if (res.status === 200 && typeof res.json?.data?.id === 'string') {
      const id = res.json.data.id;
      autoCreatedTemplates += 1;
      templateByKey.set(key, id);
      templateIdByKind.set(kind, id);
      return id;
    }
    return null;
  }

  // ---------- scheduled tasks ----------
  const scheduledEntries = [];
  let newTasksCreated = 0;
  if (cancelled) {
    normalized.scheduledTasks.forEach((raw, index) => {
      const oldId = typeof raw?.id === 'string' && raw.id ? raw.id : `legacy-task-${index}`;
      scheduledEntries.push({ oldId, outcome: 'skipped', reason: 'not_confirmed' });
    });
  } else {
    for (const [index, raw] of normalized.scheduledTasks.entries()) {
      const task = raw && typeof raw === 'object' ? raw : {};
      const oldId = typeof task.id === 'string' && task.id ? task.id : `legacy-task-${index}`;
      const rawCron = task.cronExpr ?? task.cron_expression;
      const cron = typeof rawCron === 'string' ? rawCron.trim() : '';
      const selectedTokens = Array.isArray(task.selectedTokens) ? task.selectedTokens : [];
      const kinds = [...new Set((Array.isArray(task.selectedTasks) ? task.selectedTasks : [])
        .filter((kind) => typeof kind === 'string' && kind.trim())
        .map((kind) => kind.trim()))];
      if (!cron) {
        scheduledEntries.push({ oldId, outcome: 'skipped', reason: 'missing_cron' });
        continue;
      }
      if (selectedTokens.length === 0) {
        scheduledEntries.push({ oldId, outcome: 'skipped', reason: 'missing_targets' });
        continue;
      }
      if (kinds.length === 0) {
        scheduledEntries.push({ oldId, outcome: 'skipped', reason: 'missing_task_type' });
        continue;
      }
      const targetTokenIds = [];
      let unmapped = false;
      for (const tokenOldId of selectedTokens) {
        const mapped = tokenIdByOldId.get(String(tokenOldId));
        if (!mapped) {
          unmapped = true;
          break;
        }
        targetTokenIds.push(mapped);
      }
      if (unmapped) {
        scheduledEntries.push({ oldId, outcome: 'skipped', reason: 'unmapped_target' });
        continue;
      }
      const uniqueTargets = [...new Set(targetTokenIds)];
      const newIds = [];
      let failure = null;
      for (const kind of kinds) {
        const templateId = await ensureLegacyTemplate(kind);
        if (!templateId) {
          failure = 'template_unavailable';
          break;
        }
        const res = await api('POST', '/api/v1/scheduled-tasks', {
          body: { templateId, cron, targetTokenIds: uniqueTargets },
        });
        if (res.status !== 200 || typeof res.json?.data?.id !== 'string') {
          failure = apiErrorCode(res);
          break;
        }
        const newId = res.json.data.id;
        newIds.push(newId);
        newTasksCreated += 1;
        if (task.enabled === false) {
          const pauseRes = await api('POST', `/api/v1/scheduled-tasks/${encodeURIComponent(newId)}/pause`);
          if (pauseRes.status !== 200) {
            failure = `pause_${apiErrorCode(pauseRes)}`;
            break;
          }
        }
      }
      if (failure) {
        scheduledEntries.push({ oldId, outcome: 'failed', reason: failure, newIds });
      } else {
        scheduledEntries.push({ oldId, outcome: 'migrated', newIds });
      }
    }
  }

  // ---------- user_storage ----------
  const storageEntries = [];
  if (cancelled) {
    normalized.userStorage.forEach((entry, index) => {
      storageEntries.push({
        key: typeof entry.key === 'string' ? entry.key : `legacy-storage-${index}`,
        outcome: 'skipped', reason: 'not_confirmed',
      });
    });
  } else {
    for (const [index, entry] of normalized.userStorage.entries()) {
      const key = typeof entry.key === 'string' ? entry.key : '';
      if (!STORAGE_KEY_PATTERN.test(key)) {
        storageEntries.push({
          key: key || `legacy-storage-${index}`, outcome: 'skipped', reason: 'invalid_key',
        });
        continue;
      }
      if (isSensitiveStorageKey(key)) {
        if (typeof entry.value === 'string' && entry.value.length > 0) {
          secretValues.add(entry.value);
        }
        storageEntries.push({ key, outcome: 'skipped', reason: 'sensitive_key' });
        continue;
      }
      if (isLocalOnlyStorageKey(key)) {
        storageEntries.push({ key, outcome: 'skipped', reason: 'local_only_key' });
        continue;
      }
      if (entry.value === undefined || entry.value === null) {
        storageEntries.push({ key, outcome: 'skipped', reason: 'missing_value' });
        continue;
      }
      let jsonValue = entry.value;
      if (typeof jsonValue === 'string') {
        try {
          jsonValue = JSON.parse(jsonValue);
        } catch {
          jsonValue = entry.value;
        }
      }
      const res = await api('PUT', `/api/v1/user-storage/${encodeURIComponent(key)}`, {
        body: { value: jsonValue },
        headers: { 'If-Match': '0' },
      });
      if (res.status === 200) {
        storageEntries.push({ key, outcome: 'migrated' });
      } else if (res.status === 409) {
        storageEntries.push({ key, outcome: 'skipped', reason: 'already_exists' });
      } else {
        storageEntries.push({ key, outcome: 'failed', reason: apiErrorCode(res) });
      }
    }
  }

  // ---------- reveal 抽样对拍 ----------
  const verification = { sampled: 0, matched: 0, mismatched: 0, failed: 0, sampleNewIds: [] };
  if (!cancelled) {
    const limit = Math.max(0, Math.min(Number(verifySamples) || 0, MAX_VERIFY_SAMPLES));
    const sampled = confirmCandidates
      .filter((entry) => tokenIdByOldId.has(entry.oldId))
      .slice(0, limit);
    for (const entry of sampled) {
      const newId = tokenIdByOldId.get(entry.oldId);
      verification.sampled += 1;
      verification.sampleNewIds.push(newId);
      const res = await api('POST', `/api/v1/game-tokens/${encodeURIComponent(newId)}/reveal`);
      if (res.status === 200 && typeof res.json?.data?.credential === 'string') {
        if (res.json.data.credential === entry.credential) {
          verification.matched += 1;
        } else {
          verification.mismatched += 1;
        }
      } else {
        verification.failed += 1;
      }
    }
  }

  // ---------- 对账 ----------
  const tokenCounts = {
    old: normalized.tokens.length,
    imported: countOutcome(tokenEntries, 'imported'),
    duplicate: countOutcome(tokenEntries, 'duplicate'),
    skipped: countOutcome(tokenEntries, 'skipped'),
    failed: countOutcome(tokenEntries, 'failed'),
  };
  requireReconciled('tokens', tokenCounts.old,
    tokenCounts.imported + tokenCounts.duplicate + tokenCounts.skipped + tokenCounts.failed);
  const groupCounts = {
    old: (normalized.tokenGroups ?? []).length,
    created: countOutcome(groupEntries, 'created'),
    skipped: countOutcome(groupEntries, 'skipped'),
    failed: countOutcome(groupEntries, 'failed'),
  };
  requireReconciled('tokenGroups', groupCounts.old,
    groupCounts.created + groupCounts.skipped + groupCounts.failed);
  const templateCounts = {
    old: normalized.templates.length,
    created: countOutcome(templateEntries, 'created'),
    skipped: countOutcome(templateEntries, 'skipped'),
    failed: countOutcome(templateEntries, 'failed'),
    autoCreated: autoCreatedTemplates,
  };
  requireReconciled('templates', templateCounts.old,
    templateCounts.created + templateCounts.skipped + templateCounts.failed);
  const scheduledCounts = {
    old: normalized.scheduledTasks.length,
    migrated: countOutcome(scheduledEntries, 'migrated'),
    skipped: countOutcome(scheduledEntries, 'skipped'),
    failed: countOutcome(scheduledEntries, 'failed'),
    newTasksCreated,
  };
  requireReconciled('scheduledTasks', scheduledCounts.old,
    scheduledCounts.migrated + scheduledCounts.skipped + scheduledCounts.failed);
  const storageCounts = {
    old: normalized.userStorage.length,
    migrated: countOutcome(storageEntries, 'migrated'),
    skipped: countOutcome(storageEntries, 'skipped'),
    failed: countOutcome(storageEntries, 'failed'),
  };
  requireReconciled('userStorage', storageCounts.old,
    storageCounts.migrated + storageCounts.skipped + storageCounts.failed);

  const report = {
    generatedAt: new Date().toISOString(),
    cancelled,
    counts: {
      tokens: tokenCounts,
      tokenGroups: groupCounts,
      templates: templateCounts,
      scheduledTasks: scheduledCounts,
      userStorage: storageCounts,
      logs: {
        old: normalized.logs.length,
        migrated: 0,
        skipped: normalized.logs.length,
        reason: 'not_migrated_requires_run_context',
      },
    },
    verification,
    entries: {
      tokens: tokenEntries,
      tokenGroups: groupEntries,
      templates: templateEntries,
      scheduledTasks: scheduledEntries,
      userStorage: storageEntries,
    },
    secretScan: { scanned: true, leaks: 0 },
  };

  // 报告写入前执行密钥扫描：任何明文凭据/访问令牌出现即中止，不落盘。
  const reportText = JSON.stringify(report, null, 2);
  let leaks = 0;
  for (const secret of secretValues) {
    if (typeof secret === 'string' && secret.length > 0 && reportText.includes(secret)) {
      leaks += 1;
    }
  }
  if (leaks > 0) {
    throw new Error('report secret scan failed; report was not written');
  }
  if (reportPath) {
    await fs.writeFile(reportPath, `${reportText}\n`, { encoding: 'utf8', mode: 0o600 });
  }
  return { report, reportText };
}
