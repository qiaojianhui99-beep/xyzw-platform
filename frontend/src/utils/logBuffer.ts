import type { TaskLog } from '../api/tasks'

/** 日志面板环形上限与增量轮询器（纯逻辑，便于单测）。 */
export const MAX_LOG_ENTRIES = 1000

function logKey(log: TaskLog): string {
  if (log.seq !== undefined && log.seq !== null) return `seq:${log.seq}`
  if (log.id !== undefined && log.id !== null) return `id:${log.id}`
  return `raw:${log.createdAt ?? ''}:${log.message ?? ''}`
}

function compareLogs(a: TaskLog, b: TaskLog): number {
  const seqA = a.seq ?? Number.MAX_SAFE_INTEGER
  const seqB = b.seq ?? Number.MAX_SAFE_INTEGER
  if (seqA !== seqB) return seqA - seqB
  const idA = a.id ?? 0
  const idB = b.id ?? 0
  if (idA !== idB) return idA - idB
  return (a.createdAt ?? '').localeCompare(b.createdAt ?? '')
}

/** 合并已有日志与增量日志：按 seq 去重（后到覆盖）、升序排序并截断为最近 max 条。 */
export function mergeLogs(
  existing: readonly TaskLog[],
  incoming: readonly TaskLog[],
  max = MAX_LOG_ENTRIES,
): TaskLog[] {
  const byKey = new Map<string, TaskLog>()
  for (const log of existing) {
    byKey.set(logKey(log), log)
  }
  for (const log of incoming) {
    byKey.set(logKey(log), log)
  }
  const merged = Array.from(byKey.values()).sort(compareLogs)
  if (max <= 0) return []
  return merged.length > max ? merged.slice(merged.length - max) : merged
}

/** 当前最大 seq（用于 afterSeq 增量拉取）；没有 seq 时回退为 0。 */
export function latestLogSeq(logs: readonly TaskLog[]): number {
  let max = 0
  for (const log of logs) {
    if (typeof log.seq === 'number' && log.seq > max) {
      max = log.seq
    }
  }
  return max
}

export interface LogPollerOptions {
  fetchLogs: (afterSeq: number) => Promise<TaskLog[]>
  onUpdate: (logs: TaskLog[]) => void
  isHidden?: () => boolean
  maxEntries?: number
  /** 降级轮询时承接 SSE 已收到的日志，确保 afterSeq 从最新 seq 继续。 */
  initialLogs?: readonly TaskLog[]
}

/**
 * 增量日志轮询器：
 * - 以最新 seq 作为 afterSeq 拉取；
 * - 标签页隐藏（isHidden 为 true）时跳过本次拉取；
 * - 上一次请求未完成时不并发重入；
 * - stop 后丢弃迟到的响应。
 */
export class IncrementalLogPoller {
  private logs: TaskLog[] = []
  private inFlight = false
  private stopped = false
  private readonly options: LogPollerOptions

  constructor(options: LogPollerOptions) {
    this.options = options
    if (options.initialLogs && options.initialLogs.length > 0) {
      this.logs = mergeLogs([], options.initialLogs, options.maxEntries ?? MAX_LOG_ENTRIES)
    }
  }

  getLogs(): TaskLog[] {
    return this.logs
  }

  stop(): void {
    this.stopped = true
  }

  /** 返回本次是否实际发起了拉取。 */
  async pollOnce(): Promise<boolean> {
    if (this.stopped || this.inFlight) return false
    if (this.options.isHidden?.()) return false
    this.inFlight = true
    try {
      const afterSeq = latestLogSeq(this.logs)
      const incoming = await this.options.fetchLogs(afterSeq)
      if (this.stopped) return false
      if (incoming.length > 0) {
        this.logs = mergeLogs(this.logs, incoming, this.options.maxEntries ?? MAX_LOG_ENTRIES)
        this.options.onUpdate(this.logs)
      }
      return true
    } finally {
      this.inFlight = false
    }
  }
}
