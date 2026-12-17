import type { ThemeMode } from '../stores/uiStore'

/** user_storage 乐观锁云同步辅助：保存 / 409 冲突 / 基于服务端版本重试覆盖 / 删除重置。 */

export interface StorageEntryLike {
  key?: string
  value?: unknown
  version?: number
  updatedAt?: string
}

export interface StorageWriteResult {
  conflict: boolean
  entry: StorageEntryLike | null
}

export interface StoragePort {
  get: (key: string) => Promise<StorageEntryLike>
  put: (key: string, value: unknown, ifMatch: number) => Promise<StorageWriteResult>
  remove: (key: string, ifMatch?: number) => Promise<StorageWriteResult>
}

export type SaveOutcome =
  | { status: 'saved'; entry: StorageEntryLike }
  | { status: 'conflict'; serverEntry: StorageEntryLike }

export type DeleteOutcome =
  | { status: 'deleted' }
  | { status: 'conflict'; serverEntry: StorageEntryLike }

export const USER_PREFERENCES_KEY = 'userPreferences'
export const STORAGE_KEY_PATTERN = /^[A-Za-z0-9_.:-]{1,128}$/

export function validateStorageKey(key: string): string | null {
  const trimmed = key.trim()
  if (!trimmed) return '请输入存储键名'
  if (!STORAGE_KEY_PATTERN.test(trimmed)) {
    return '键名仅支持字母、数字与 _ . : -，长度 1～128'
  }
  if (/token|password|secret|credential/i.test(trimmed)) {
    return '键名包含敏感子串，禁止用于云同步'
  }
  return null
}

async function resolveServerEntry(
  port: StoragePort,
  key: string,
  entry: StorageEntryLike | null,
): Promise<StorageEntryLike> {
  if (entry) return entry
  return port.get(key)
}

/** 以指定版本（0 表示创建）写入；409 时返回服务端最新版供用户决策。 */
export async function saveStorageKey(
  port: StoragePort,
  key: string,
  value: unknown,
  ifMatch: number,
): Promise<SaveOutcome> {
  const outcome = await port.put(key, value, ifMatch)
  if (!outcome.conflict) {
    return { status: 'saved', entry: outcome.entry ?? { key, value, version: ifMatch + 1 } }
  }
  return { status: 'conflict', serverEntry: await resolveServerEntry(port, key, outcome.entry) }
}

/** 用户确认“重试覆盖”：以冲突返回的服务端最新版本作为 If-Match 再写一次。 */
export async function retrySaveWithServerVersion(
  port: StoragePort,
  key: string,
  localValue: unknown,
  serverEntry: StorageEntryLike,
): Promise<SaveOutcome> {
  return saveStorageKey(port, key, localValue, serverEntry.version ?? 0)
}

/** 删除 / 重置键；409 时返回服务端最新版供用户决策。 */
export async function resetStorageKey(
  port: StoragePort,
  key: string,
  ifMatch?: number,
): Promise<DeleteOutcome> {
  const outcome = await port.remove(key, ifMatch)
  if (!outcome.conflict) {
    return { status: 'deleted' }
  }
  return { status: 'conflict', serverEntry: await resolveServerEntry(port, key, outcome.entry) }
}

export interface UserPreferences {
  themeMode?: ThemeMode
  sidebarCollapsed?: boolean
}

/** 从 user_storage 的 userPreferences 值中安全提取偏好字段。 */
export function extractUserPreferences(value: unknown): UserPreferences {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return {}
  const record = value as Record<string, unknown>
  const result: UserPreferences = {}
  if (record.themeMode === 'light' || record.themeMode === 'dark') {
    result.themeMode = record.themeMode
  }
  if (typeof record.sidebarCollapsed === 'boolean') {
    result.sidebarCollapsed = record.sidebarCollapsed
  }
  return result
}

export function buildUserPreferences(themeMode: ThemeMode, sidebarCollapsed: boolean): {
  themeMode: ThemeMode
  sidebarCollapsed: boolean
} {
  return { themeMode, sidebarCollapsed }
}
