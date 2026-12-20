/** 统一 TanStack Query Key 工厂，写操作完成后按域精准失效。 */
export const queryKeys = {
  tokens: ['game-tokens'] as const,
  dashboardOverview: ['dashboard-overview'] as const,
  notificationEndpoints: ['notification-endpoints'] as const,
  tokenGroups: ['game-token-groups'] as const,
  tokenRoles: (tokenId: string) => ['game-token-roles', tokenId] as const,
  taskTemplates: ['task-templates'] as const,
  taskTemplatesWithDeleted: ['task-templates', 'with-deleted'] as const,
  scheduledTasks: ['scheduled-tasks'] as const,
  scheduledTasksWithArchived: ['scheduled-tasks', 'with-archived'] as const,
  taskRuns: (taskId: string, page: number, size: number) =>
    ['task-runs', taskId, page, size] as const,
  taskRunDetail: (runId: string) => ['task-run', runId] as const,
  userStorageMeta: ['user-storage-meta'] as const,
  userStorageKey: (key: string) => ['user-storage', key] as const,
  auditLogs: (params: Record<string, unknown>) => ['admin-audit-logs', params] as const,
}
