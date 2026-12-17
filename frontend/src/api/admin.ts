import { http, unwrap } from '../utils/request'
import type { components } from '../types/api.gen'

export type AuditLogPage = components['schemas']['AuditLogPage']
export type AuditLogItem = components['schemas']['AuditLogView']

export interface AuditLogQuery {
  userId?: string
  action?: string
  from?: string
  to?: string
  page?: number
  size?: number
}

export const adminApi = {
  listAuditLogs: async (params: AuditLogQuery): Promise<AuditLogPage> =>
    unwrap<AuditLogPage>(await http.get('/admin/audit-logs', { params })),

  kickUser: async (userId: string): Promise<void> => {
    await http.delete(`/admin/users/${encodeURIComponent(userId)}/sessions`)
  },
}
