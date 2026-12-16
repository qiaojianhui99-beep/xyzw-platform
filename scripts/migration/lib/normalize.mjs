/**
 * 旧浏览器快照归一化（T9）。
 * 输入可以是 canonical snapshot（顶层 tokens/templates/scheduledTasks/userStorage/logs），
 * 也可以是包含 localStorage / indexedDB 的原始导出。只读取结构，不打印任何值。
 */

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

function firstStorage(...candidates) {
  for (const candidate of candidates) {
    if (candidate == null) {
      continue;
    }
    const entries = normalizeStorageEntries(candidate);
    if (entries.length > 0) {
      return entries;
    }
  }
  return [];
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
    tokens: firstArray(snapshot.tokens, local.tokens, local.xyzw_tokens, local.tokenData, idb.tokens),
    templates: firstArray(snapshot.templates, local.templates, local.taskTemplates, idb.templates),
    scheduledTasks: firstArray(snapshot.scheduledTasks, local.scheduledTasks,
      local.scheduled_tasks, local.xyzw_scheduled_tasks, idb.scheduledTasks),
    userStorage: firstStorage(snapshot.userStorage, local.userStorage, local.user_storage,
      local.xyzw_storage, idb.userStorage, idb.user_storage),
    logs: firstArray(snapshot.logs, snapshot.taskLogs, local.logs, local.taskLogs, idb.logs,
      idb.taskLogs),
  };
}
