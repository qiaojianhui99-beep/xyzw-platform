import { describe, expect, it, vi } from 'vitest'
import type { TaskLog } from '../api/tasks'
import { IncrementalLogPoller, latestLogSeq, mergeLogs } from './logBuffer'

function log(seq: number, message = `line-${seq}`): TaskLog {
  return { id: seq, seq, level: 'INFO', message, createdAt: '2026-12-17T00:00:00Z' }
}

describe('logBuffer', () => {
  it('dedupes by seq, sorts ascending and keeps the latest max entries', () => {
    const existing = [log(3), log(1), log(2)]
    const incoming = [log(2, 'line-2-updated'), log(4), log(5)]
    const merged = mergeLogs(existing, incoming, 4)
    expect(merged.map((l) => l.seq)).toEqual([2, 3, 4, 5])
    expect(merged[0].message).toBe('line-2-updated')
    expect(latestLogSeq(merged)).toBe(5)
  })

  it('truncates oversized batches as a ring buffer', () => {
    const batch = Array.from({ length: 12 }, (_, idx) => log(idx + 1))
    const merged = mergeLogs([], batch, 10)
    expect(merged).toHaveLength(10)
    expect(merged[0].seq).toBe(3)
    expect(merged[9].seq).toBe(12)
  })

  it('polls incrementally using the latest seq as afterSeq', async () => {
    const fetchLogs = vi
      .fn<(afterSeq: number) => Promise<TaskLog[]>>()
      .mockResolvedValueOnce([log(1), log(2)])
      .mockResolvedValueOnce([log(2), log(3)])
      .mockResolvedValueOnce([])
    const updates: Array<number[]> = []
    const poller = new IncrementalLogPoller({
      fetchLogs,
      onUpdate: (logs) => updates.push(logs.map((l) => l.seq ?? 0)),
    })

    await poller.pollOnce()
    await poller.pollOnce()
    await poller.pollOnce()

    expect(fetchLogs.mock.calls.map((c) => c[0])).toEqual([0, 2, 3])
    expect(updates).toEqual([
      [1, 2],
      [1, 2, 3],
    ])
  })

  it('skips polling while tab is hidden and resumes when visible', async () => {
    let hidden = true
    const fetchLogs = vi.fn(async () => [log(1)])
    const onUpdate = vi.fn()
    const poller = new IncrementalLogPoller({
      fetchLogs,
      onUpdate,
      isHidden: () => hidden,
    })

    expect(await poller.pollOnce()).toBe(false)
    expect(fetchLogs).not.toHaveBeenCalled()

    hidden = false
    expect(await poller.pollOnce()).toBe(true)
    expect(fetchLogs).toHaveBeenCalledWith(0)
    expect(onUpdate).toHaveBeenCalledTimes(1)
  })

  it('does not re-enter while a poll is in flight and drops responses after stop', async () => {
    let resolveFirst!: (logs: TaskLog[]) => void
    const fetchLogs = vi.fn(
      () =>
        new Promise<TaskLog[]>((resolve) => {
          resolveFirst = resolve
        }),
    )
    const onUpdate = vi.fn()
    const poller = new IncrementalLogPoller({ fetchLogs, onUpdate })

    const first = poller.pollOnce()
    expect(await poller.pollOnce()).toBe(false)
    expect(fetchLogs).toHaveBeenCalledTimes(1)

    poller.stop()
    resolveFirst([log(1)])
    expect(await first).toBe(false)
    expect(onUpdate).not.toHaveBeenCalled()
  })

  it('can be seeded with logs already received from SSE so afterSeq continues from the latest seq', async () => {
    const fetchLogs = vi
      .fn<(afterSeq: number) => Promise<TaskLog[]>>()
      .mockResolvedValueOnce([log(4)])
    const updates: Array<number[]> = []
    const poller = new IncrementalLogPoller({
      fetchLogs,
      onUpdate: (logs) => updates.push(logs.map((l) => l.seq ?? 0)),
      initialLogs: [log(1), log(3)],
    })
    expect(poller.getLogs().map((l) => l.seq)).toEqual([1, 3])
    await poller.pollOnce()
    expect(fetchLogs.mock.calls.map((c) => c[0])).toEqual([3])
    expect(updates).toEqual([[1, 3, 4]])
  })
})
