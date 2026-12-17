/**
 * 旧浏览器快照归一化（T9）。
 * 输入可以是 canonical snapshot（顶层 tokens/templates/scheduledTasks/tokenGroups/userStorage/logs），
 * 也可以是包含 localStorage / indexedDB 的原始 xyzw-helper 导出（真实键名：gameTokens、task-templates、
 * scheduledTasks、tokenGroups 以及平铺在 localStorage 顶层的设置键）。只读取结构，不打印任何值。
 */

const STRUCTURED_LOCAL_KEYS = new Set([
  'gameTokens',
  'tokens',
  'xyzw_tokens',
  'tokenData',
  'task-templates',
  'templates',
  'taskTemplates',
  'scheduledTasks',
  'scheduled_tasks',
  'xyzw_scheduled_tasks',
  'tokenGroups',
  'gameRoles',
  'logs',
  'taskLogs',
  'userStorage',
  'user_storage',
  'xyzw_storage',
]);

function tryJson(text) {
  if (typeof text !== 'string') {
    return undefined;
  }
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

function toRecords(value) {
  const parsed = tryJson(value) ?? value;
  if (Array.isArray(parsed)) {
    return parsed;
  }
  if (parsed && typeof parsed === 'object') {
    if (Array.isArray(parsed.records)) {
      return parsed.records;
    }
    if (Array.isArray(parsed.items)) {
      return parsed.items;
    }
  }
  return undefined;
}

function firstArray(...candidates) {
  for (const candidate of candidates) {
    const records = toRecords(candidate);
    if (records) {
      return records;
    }
  }
  return [];
}

function normalizeStorageEntries(raw) {
  const parsed = tryJson(raw) ?? raw;
  if (Array.isArray(parsed)) {
    return parsed
      .filter((entry) => entry && typeof entry.key === 'string')
      .map((entry) => ({ key: entry.key, value: entry.value }));
  }
  if (parsed && typeof parsed === 'object') {
    const records = Array.isArray(parsed.records) ? parsed.records : null;
    if (records) {
      return normalizeStorageEntries(records);
    }
    return Object.entries(parsed)
      .map(([key, value]) => {
        if (value && typeof value === 'object' && !Array.isArray(value) && 'value' in value) {
          return { key, value: value.value };
        }
        return { key, value };
      });
  }
  return [];
}

function firstStorage(local, ...candidates) {
  for (const candidate of candidates) {
    if (candidate == null) {
      continue;
    }
    const entries = normalizeStorageEntries(candidate);
    if (entries.length > 0) {
      return entries;
    }
  }
  // 兼容原始 xyzw-helper storage.snapshot() / localStorage 平铺导出：提取剩余顶层键
  const flat = Object.entries(local)
    .filter(([key]) => !STRUCTURED_LOCAL_KEYS.has(key))
    .map(([key, value]) => ({ key, value }));
  return flat;
}

export function normalizeSnapshot(snapshot) {
  if (!snapshot || typeof snapshot !== 'object' || Array.isArray(snapshot)) {
    throw new Error('snapshot must be a JSON object');
  }
  const local = snapshot.localStorage && typeof snapshot.localStorage === 'object'
    ? snapshot.localStorage : {};
  const idb = snapshot.indexedDB && typeof snapshot.indexedDB === 'object'
    ? snapshot.indexedDB : {};

  return {
    tokens: firstArray(
      snapshot.tokens,
      local.gameTokens,
      idb.gameTokens,
      local.tokens,
      local.xyzw_tokens,
      local.tokenData,
      idb.tokens,
    ),
    templates: firstArray(
      snapshot.templates,
      local['task-templates'],
      idb['task-templates'],
      local.templates,
      local.taskTemplates,
      idb.templates,
    ),
    scheduledTasks: firstArray(
      snapshot.scheduledTasks,
      local.scheduledTasks,
      local.scheduled_tasks,
      local.xyzw_scheduled_tasks,
      idb.scheduledTasks,
    ),
    tokenGroups: firstArray(
      snapshot.tokenGroups,
      local.tokenGroups,
      idb.tokenGroups,
    ),
    userStorage: firstStorage(
      local,
      snapshot.userStorage,
      local.userStorage,
      local.user_storage,
      local.xyzw_storage,
      idb.userStorage,
      idb.user_storage,
    ),
    logs: firstArray(
      snapshot.logs,
      snapshot.taskLogs,
      local.logs,
      local.taskLogs,
      idb.logs,
      idb.taskLogs,
    ),
  };
}
