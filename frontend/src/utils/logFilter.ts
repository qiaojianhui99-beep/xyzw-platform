import type { TaskLog } from '../api/tasks'

export type LogLevelCategory = 'INFO' | 'WARN' | 'ERROR'

export const ALL_LOG_LEVELS: readonly LogLevelCategory[] = ['INFO', 'WARN', 'ERROR']

export interface RunLogFilter {
  readonly levels: readonly LogLevelCategory[]
  readonly keyword: string
  readonly account: string
}

export const DEFAULT_RUN_LOG_FILTER: RunLogFilter = {
  levels: ALL_LOG_LEVELS,
  keyword: '',
  account: '',
}

/**
 * 归一化日志级别（兼容大小写，WARN 包含 WARNING，ERROR 包含 FATAL）。
 */
export function normalizeLogLevel(level?: string): LogLevelCategory | 'OTHER' {
  switch ((level ?? '').trim().toUpperCase()) {
    case 'INFO':
      return 'INFO'
    case 'WARN':
    case 'WARNING':
      return 'WARN'
    case 'ERROR':
    case 'FATAL':
      return 'ERROR'
    default:
      return 'OTHER'
  }
}

const ACCOUNT_PREFIX_PATTERN = /^\s*\[([^[\]]+)\]/

/**
 * 从日志消息开头 `[账号名]` 提取账号名；无匹配返回 null。
 */
export function extractLogAccountName(message?: string): string | null {
  if (!message) return null
  const match = ACCOUNT_PREFIX_PATTERN.exec(message)
  if (!match) return null
  const name = match[1].trim()
  return name.length > 0 ? name : null
}

/**
 * 从日志列表中提取所有去重且保序的账号名列表。
 */
export function extractLogAccountNames(logs: readonly TaskLog[]): string[] {
  const seen = new Set<string>()
  const names: string[] = []
  for (const log of logs) {
    const name = extractLogAccountName(log.message)
    if (name && !seen.has(name)) {
      seen.add(name)
      names.push(name)
    }
  }
  return names
}

/** 是否存在生效中的筛选条件。 */
export function hasActiveLogFilter(filter: RunLogFilter): boolean {
  const allLevelsSelected =
    ALL_LOG_LEVELS.every((lvl) => filter.levels.includes(lvl)) &&
    filter.levels.length >= ALL_LOG_LEVELS.length
  return !allLevelsSelected || filter.keyword.trim().length > 0 || filter.account.trim().length > 0
}

/**
 * 纯客户端日志筛选：不改动原始 logs 缓存，不重新订阅 SSE。
 * - levels：多选 INFO / WARN / ERROR；当三者全选时保留 OTHER（如 DEBUG）；
 * - keyword：对 message 做大小写不敏感 contains；
 * - account：匹配消息前缀 `[账号名]` 完整相等或 message 包含（大小写不敏感）。
 */
export function filterRunLogs(logs: readonly TaskLog[], filter: RunLogFilter): TaskLog[] {
  const selectedLevels = new Set<LogLevelCategory>(filter.levels)
  const allStandardLevelsSelected = ALL_LOG_LEVELS.every((lvl) => selectedLevels.has(lvl))
  const keyword = filter.keyword.trim().toLowerCase()
  const account = filter.account.trim()
  const accountLower = account.toLowerCase()

  return logs.filter((log) => {
    const category = normalizeLogLevel(log.level)
    if (category === 'OTHER') {
      if (!allStandardLevelsSelected) return false
    } else if (!selectedLevels.has(category)) {
      return false
    }

    const message = log.message ?? ''
    if (keyword && !message.toLowerCase().includes(keyword)) {
      return false
    }

    if (account) {
      const extracted = extractLogAccountName(message)
      const exactAccountMatch = extracted !== null && extracted.toLowerCase() === accountLower
      const messageContains = message.toLowerCase().includes(accountLower)
      if (!exactAccountMatch && !messageContains) {
        return false
      }
    }

    return true
  })
}
