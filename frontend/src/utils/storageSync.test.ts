import { describe, expect, it } from 'vitest'
import {
  buildUserPreferences,
  extractUserPreferences,
  resetStorageKey,
  retrySaveWithServerVersion,
  saveStorageKey,
  validateStorageKey,
  type StorageEntryLike,
  type StoragePort,
} from './storageSync'

/** 内存版 user_storage：版本从 1 起，If-Match 不匹配返回 409 + 最新版。 */
function createFakePort(initial: Record<string, { value: unknown; version: number }> = {}) {
  const store = new Map<string, { value: unknown; version: number }>(
    Object.entries(initial).map(([key, entry]) => [key, { ...entry }]),
  )
  const calls: Array<{ op: string; key: string; ifMatch?: number }> = []
  const port: StoragePort = {
    get: async (key) => {
      const entry = store.get(key)
      if (!entry) throw new Error('STORAGE_NOT_FOUND')
      return { key, value: entry.value, version: entry.version } satisfies StorageEntryLike
    },
    put: async (key, value, ifMatch) => {
      calls.push({ op: 'put', key, ifMatch })
      const current = store.get(key)
      const ok = current ? ifMatch === current.version : ifMatch === 0
      if (!ok) {
        return {
          conflict: true,
          entry: current ? { key, value: current.value, version: current.version } : null,
        }
      }
      const next = { value, version: (current?.version ?? 0) + 1 }
      store.set(key, next)
      return { conflict: false, entry: { key, value, version: next.version } }
    },
    remove: async (key, ifMatch) => {
      calls.push({ op: 'remove', key, ifMatch })
      const current = store.get(key)
      if (ifMatch !== undefined && current && ifMatch !== current.version) {
        return {
          conflict: true,
          entry: { key, value: current.value, version: current.version },
        }
      }
      store.delete(key)
      return { conflict: false, entry: null }
    },
  }
  return { port, store, calls }
}

describe('storageSync 409 冲突恢复流程', () => {
  it('creates a key with If-Match 0 and reports conflict with server entry', async () => {
    const { port } = createFakePort()
    const created = await saveStorageKey(port, 'userPreferences', { themeMode: 'dark' }, 0)
    expect(created.status).toBe('saved')
    if (created.status === 'saved') expect(created.entry.version).toBe(1)

    const conflict = await saveStorageKey(port, 'userPreferences', { themeMode: 'light' }, 0)
    expect(conflict.status).toBe('conflict')
    if (conflict.status === 'conflict') {
      expect(conflict.serverEntry.version).toBe(1)
      expect(conflict.serverEntry.value).toEqual({ themeMode: 'dark' })
    }
  })

  it('retries overwrite with the server version after a 409 conflict', async () => {
    const { port, store, calls } = createFakePort({
      userPreferences: { value: { themeMode: 'dark', sidebarCollapsed: false }, version: 3 },
    })
    const localValue = buildUserPreferences('light', true)

    const first = await saveStorageKey(port, 'userPreferences', localValue, 2)
    expect(first.status).toBe('conflict')
    if (first.status !== 'conflict') return

    const retried = await retrySaveWithServerVersion(
      port,
      'userPreferences',
      localValue,
      first.serverEntry,
    )
    expect(retried.status).toBe('saved')
    if (retried.status === 'saved') expect(retried.entry.version).toBe(4)
    expect(store.get('userPreferences')?.value).toEqual(localValue)
    expect(calls.map((c) => c.ifMatch)).toEqual([2, 3])
  })

  it('keeps returning conflict when server version changes again during retry', async () => {
    const { port } = createFakePort({
      batchSettings: { value: { size: 10 }, version: 2 },
    })
    // store 有新版本（v2），客户端携带 v1 → 409
    const first = await saveStorageKey(port, 'batchSettings', { size: 20 }, 1)
    expect(first.status).toBe('conflict')
    // 用过期服务端版本 v1 重试仍冲突
    const retried = await retrySaveWithServerVersion(
      port,
      'batchSettings',
      { size: 20 },
      { value: { size: 10 }, version: 1 },
    )
    expect(retried.status).toBe('conflict')
    if (retried.status === 'conflict') expect(retried.serverEntry.version).toBe(2)
  })

  it('reports delete conflict and succeeds when retried with latest version', async () => {
    const { port, store } = createFakePort({
      theme: { value: { mode: 'dark' }, version: 5 },
    })
    const stale = await resetStorageKey(port, 'theme', 4)
    expect(stale.status).toBe('conflict')
    if (stale.status !== 'conflict') return
    expect(stale.serverEntry.version).toBe(5)

    const retried = await resetStorageKey(port, 'theme', stale.serverEntry.version)
    expect(retried.status).toBe('deleted')
    expect(store.has('theme')).toBe(false)
  })

  it('falls back to GET when conflict response carries no entry', async () => {
    const { port } = createFakePort({ theme: { value: { mode: 'dark' }, version: 2 } })
    const portWithoutConflictBody: StoragePort = {
      ...port,
      put: async () => ({ conflict: true, entry: null }),
    }
    const outcome = await saveStorageKey(portWithoutConflictBody, 'theme', { mode: 'light' }, 1)
    expect(outcome.status).toBe('conflict')
    if (outcome.status === 'conflict') expect(outcome.serverEntry.version).toBe(2)
  })
})

describe('storageSync 辅助函数', () => {
  it('validates storage keys and blocks sensitive substrings', () => {
    expect(validateStorageKey('batchSettings')).toBeNull()
    expect(validateStorageKey('userPreferences')).toBeNull()
    expect(validateStorageKey('')).toContain('请输入')
    expect(validateStorageKey('bad key')).toContain('仅支持')
    expect(validateStorageKey('myToken')).toContain('敏感')
    expect(validateStorageKey('apiPassword')).toContain('敏感')
  })

  it('extracts only valid preference fields', () => {
    expect(extractUserPreferences({ themeMode: 'dark', sidebarCollapsed: true, extra: 1 })).toEqual({
      themeMode: 'dark',
      sidebarCollapsed: true,
    })
    expect(extractUserPreferences({ themeMode: 'blue', sidebarCollapsed: 'yes' })).toEqual({})
    expect(extractUserPreferences(null)).toEqual({})
    expect(extractUserPreferences([1, 2])).toEqual({})
  })
})
