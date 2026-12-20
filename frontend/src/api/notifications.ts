import { http, unwrap } from '../utils/request'
import type { components } from '../types/api.gen'

export type NotificationEndpoint = components['schemas']['NotificationEndpointView']
export type NotificationEndpointCreatePayload = components['schemas']['NotificationEndpointCreateRequest']
export type NotificationEndpointUpdatePayload = components['schemas']['NotificationEndpointUpdateRequest']

/** 用户级通知端点 API（P8-3.2）：列表/回调只返回主机与尾号，URL 不回显。 */
export const notificationsApi = {
  list: async (): Promise<NotificationEndpoint[]> =>
    unwrap<NotificationEndpoint[]>(await http.get('/notification-endpoints')),

  create: async (payload: NotificationEndpointCreatePayload): Promise<NotificationEndpoint> =>
    unwrap<NotificationEndpoint>(await http.post('/notification-endpoints', payload)),

  update: async (
    id: string,
    payload: NotificationEndpointUpdatePayload,
  ): Promise<NotificationEndpoint> =>
    unwrap<NotificationEndpoint>(
      await http.put(`/notification-endpoints/${encodeURIComponent(id)}`, payload),
    ),

  remove: async (id: string): Promise<void> => {
    await http.delete(`/notification-endpoints/${encodeURIComponent(id)}`)
  },
}
