import type { components } from '../types/api.gen'

export type DashboardOverview = components['schemas']['DashboardOverviewView']

export interface DashboardDerivedState {
  activeTokens: number
  expiredTokens: number
  totalTokens: number
  enabledSchedules: number
  totalSchedules: number
  pendingOrRunning: number
  canceledLast24h: number
  failedLast24h: number
  unknownSteps: number
  unknownRuns: number
  hasAttention: boolean
  firstUnknownRunId: string | null
  maxTrendTotal: number
  trend: Array<{
    date: string
    total: number
    succeeded: number
    failed: number
    widthPercent: number
  }>
}

/** 将 Dashboard 概览投影为页面可直接渲染的派生状态；不读取或保存任何凭据字段。 */
export function deriveDashboardState(
  overview: DashboardOverview | undefined,
): DashboardDerivedState {
  const recentRuns = overview?.recentRuns ?? []
  const trend = (overview?.last7Days ?? []).map((day) => ({
    date: day.date ?? '',
    total: day.total ?? 0,
    succeeded: day.succeeded ?? 0,
    failed: day.failed ?? 0,
  }))
  const maxTrendTotal = Math.max(1, ...trend.map((day) => day.total))
  const unknownSteps = overview?.unknownSteps ?? 0
  const unknownRuns = overview?.unknownRuns ?? 0
  const failedLast24h = overview?.last24Hours?.failed ?? 0
  const expiredTokens = overview?.expiredTokens ?? 0
  const firstUnknownRun = recentRuns.find((run) => (run.unknownStepCount ?? 0) > 0)

  return {
    activeTokens: overview?.activeTokens ?? 0,
    expiredTokens,
    totalTokens: overview?.totalTokens ?? 0,
    enabledSchedules: overview?.enabledSchedules ?? 0,
    totalSchedules: overview?.totalSchedules ?? 0,
    pendingOrRunning: overview?.last24Hours?.pendingOrRunning ?? 0,
    canceledLast24h: overview?.last24Hours?.canceled ?? 0,
    failedLast24h,
    unknownSteps,
    unknownRuns,
    hasAttention: unknownSteps > 0 || expiredTokens > 0 || failedLast24h > 0,
    firstUnknownRunId: firstUnknownRun?.id ?? null,
    maxTrendTotal,
    trend: trend.map((day) => ({
      ...day,
      widthPercent: day.total === 0 ? 0 : Math.max(4, Math.round((day.total / maxTrendTotal) * 100)),
    })),
  }
}
