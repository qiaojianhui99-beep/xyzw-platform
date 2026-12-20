import { http, unwrap } from '../utils/request'
import type { components } from '../types/api.gen'

export type DashboardOverview = components['schemas']['DashboardOverviewView']

/** 控制台聚合概览（P8-3.4）：只返回当前用户数据。 */
export const dashboardApi = {
  overview: async (): Promise<DashboardOverview> =>
    unwrap<DashboardOverview>(await http.get('/dashboard/overview')),
}
