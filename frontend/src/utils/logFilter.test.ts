import { describe, expect, it } from 'vitest'
import type { TaskLog } from '../api/tasks'
import {
  DEFAULT_RUN_LOG_FILTER,
  extractLogAccountName,
  extractLogAccountNames,
  filterRunLogs,
  hasActiveLogFilter,
  normalizeLogLevel,
} from './logFilter'

const SAMPLE_LOGS: TaskLog[] = [
  { id: 1, seq: 1, level: 'INFO', message: '[主力号] role_sync 成功 Lv.4000', createdAt: '2026-12-18T10:00:00Z' },
  { id: 2, seq: 2, level: 'WARNING', message: '[小号B] 竞技场不在开放时间窗', createdAt: '2026-12-18T10:00:01Z' },
  { id: 3, seq: 3, level: 'ERROR', message: '[主力号] 凭据失效 (200760)', createdAt: '2026-12-18T10:00:02Z' },
  { id: 4, seq: 4, level: 'fatal', message: '[小号B] 写后响应超时，标记 UNKNOWN', createdAt: '2026-12-18T10:00:03Z' },
  { id: 5, seq: 5, level: 'DEBUG', message: 'Worker 心跳正常', createdAt: '2026-12-18T10:00:04Z' },
]

describe('logFilter', () => {
  it('normalizes log levels case-insensitively including WARNING and FATAL', () => {
    expect(normalizeLogLevel('info')).toBe('INFO')
    expect(normalizeLogLevel('WARN')).toBe('WARN')
    expect(normalizeLogLevel('warning')).toBe('WARN')
    expect(normalizeLogLevel('error')).toBe('ERROR')
    expect(normalizeLogLevel('FATAL')).toBe('ERROR')
    expect(normalizeLogLevel('DEBUG')).toBe('OTHER')
    expect(normalizeLogLevel(undefined)).toBe('OTHER')
  })

  it('extracts unique ordered account names from [account] prefixes', () => {
    expect(extractLogAccountName('[主力号] 开始执行')).toBe('主力号')
    expect(extractLogAccountName('  [Acc-01] ok')).toBe('Acc-01')
    expect(extractLogAccountName('普通系统日志')).toBeNull()
    expect(extractLogAccountNames(SAMPLE_LOGS)).toEqual(['主力号', '小号B'])
  })

  it('filters logs by level, keyword, account and combinations without mutating source', () => {
    // 默认全选：保留全部（含 DEBUG）
    expect(hasActiveLogFilter(DEFAULT_RUN_LOG_FILTER)).toBe(false)
    expect(filterRunLogs(SAMPLE_LOGS, DEFAULT_RUN_LOG_FILTER)).toHaveLength(5)

    // 仅看 WARN（匹配 WARNING）
    const warnOnly = filterRunLogs(SAMPLE_LOGS, { ...DEFAULT_RUN_LOG_FILTER, levels: ['WARN'] })
    expect(warnOnly.map((l) => l.seq)).toEqual([2])
    expect(hasActiveLogFilter({ ...DEFAULT_RUN_LOG_FILTER, levels: ['WARN'] })).toBe(true)

    // 仅看 ERROR（匹配 ERROR + fatal）
    const errOnly = filterRunLogs(SAMPLE_LOGS, { ...DEFAULT_RUN_LOG_FILTER, levels: ['ERROR'] })
    expect(errOnly.map((l) => l.seq)).toEqual([3, 4])

    // 关键词（大小写不敏感）
    const keywordMatch = filterRunLogs(SAMPLE_LOGS, {
      ...DEFAULT_RUN_LOG_FILTER,
      keyword: 'unknown',
    })
    expect(keywordMatch.map((l) => l.seq)).toEqual([4])

    // 按账号名筛选
    const accountMatch = filterRunLogs(SAMPLE_LOGS, {
      ...DEFAULT_RUN_LOG_FILTER,
      account: '主力号',
    })
    expect(accountMatch.map((l) => l.seq)).toEqual([1, 3])

    // 组合筛选：小号B + ERROR + 超时
    const combined = filterRunLogs(SAMPLE_LOGS, {
      levels: ['ERROR'],
      keyword: '超时',
      account: '小号B',
    })
    expect(combined.map((l) => l.seq)).toEqual([4])
    expect(SAMPLE_LOGS).toHaveLength(5)
  })
})
