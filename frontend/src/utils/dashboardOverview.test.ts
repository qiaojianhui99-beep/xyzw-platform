import { describe, expect, it } from 'vitest'
import { deriveDashboardState } from './dashboardOverview'

describe('deriveDashboardState', () => {
  it('derives counts, attention flags, first UNKNOWN run and bounded trend widths', () => {
    const state = deriveDashboardState({
      activeTokens: 2,
      expiredTokens: 1,
      revokedTokens: 1,
      totalTokens: 4,
      enabledSchedules: 3,
      totalSchedules: 5,
      last24Hours: { total: 9, succeeded: 5, failed: 2, timeout: 1, canceled: 1, pendingOrRunning: 0 },
      last7Days: [
        { date: '2026-12-14', total: 0, succeeded: 0, failed: 0 },
        { date: '2026-12-15', total: 2, succeeded: 1, failed: 1 },
        { date: '2026-12-16', total: 8, succeeded: 8, failed: 0 },
      ],
      recentRuns: [
        { id: 'run-ok', status: 'SUCCEEDED', unknownStepCount: 0 },
        { id: 'run-unknown', status: 'FAILED', unknownStepCount: 2 },
      ],
      unknownSteps: 2,
      unknownRuns: 1,
    })

    expect(state.activeTokens).toBe(2)
    expect(state.expiredTokens).toBe(1)
    expect(state.totalTokens).toBe(4)
    expect(state.enabledSchedules).toBe(3)
    expect(state.pendingOrRunning).toBe(0)
    expect(state.canceledLast24h).toBe(1)
    expect(state.hasAttention).toBe(true)
    expect(state.firstUnknownRunId).toBe('run-unknown')
    expect(state.maxTrendTotal).toBe(8)
    expect(state.trend[0].widthPercent).toBe(0)
    expect(state.trend[1].widthPercent).toBe(25)
    expect(state.trend[2].widthPercent).toBe(100)
  })

  it('returns safe zero state and no attention when overview is undefined', () => {
    const state = deriveDashboardState(undefined)
    expect(state.activeTokens).toBe(0)
    expect(state.totalTokens).toBe(0)
    expect(state.hasAttention).toBe(false)
    expect(state.firstUnknownRunId).toBeNull()
    expect(state.maxTrendTotal).toBe(1)
    expect(state.trend).toEqual([])
  })

  it('does not treat as attention when only successful runs exist', () => {
    const state = deriveDashboardState({
      activeTokens: 1,
      expiredTokens: 0,
      totalTokens: 1,
      last24Hours: { total: 2, succeeded: 2, failed: 0, timeout: 0, canceled: 0, pendingOrRunning: 1 },
      last7Days: [],
      recentRuns: [],
      unknownSteps: 0,
      unknownRuns: 0,
    })
    expect(state.hasAttention).toBe(false)
    expect(state.pendingOrRunning).toBe(1)
    expect(state.canceledLast24h).toBe(0)
  })
})
