import axios, { AxiosError, type AxiosInstance } from 'axios'
import { useAuthStore } from '../stores/authStore'

/** 统一业务实例：Bearer 注入 + 401 单飞刷新（T7 实装完整逻辑）。 */
export const http: AxiosInstance = axios.create({
  baseURL: '/api/v1',
  timeout: 15000,
  xsrfCookieName: 'XSRF-TOKEN',
  xsrfHeaderName: 'X-XSRF-TOKEN',
})

http.interceptors.request.use((config) => {
  const token = useAuthStore.getState().accessToken
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (resp) => resp,
  async (error: AxiosError) => {
    // TODO(T7): 401 + AUTH_ACCESS_EXPIRED → navigator.locks('xyzw-auth-refresh') 单飞刷新，
    // 成功后更新 authStore 并经 BroadcastChannel('xyzw-auth') 广播、重放队列；
    // AUTH_REFRESH_INVALID / SESSION_REVOKED / UNAUTHENTICATED → clearAuth + queryClient.clear() + 跳 /login。
    return Promise.reject(error)
  },
)

/** 独立刷新实例：不经 401 拦截器，避免刷新请求自身触发刷新死循环。 */
export const refreshClient: AxiosInstance = axios.create({
  baseURL: '/api/v1',
  timeout: 15000,
  xsrfCookieName: 'XSRF-TOKEN',
  xsrfHeaderName: 'X-XSRF-TOKEN',
})

/** 提取统一响应体（{code,message,data,requestId}）。 */
export function unwrap<T>(resp: { data: { code: string; message: string; data: T } }): T {
  return resp.data.data
}

export function apiErrorCode(error: unknown): string | null {
  if (error instanceof AxiosError && error.response?.data && typeof error.response.data === 'object') {
    const body = error.response.data as { code?: string }
    return body.code ?? null
  }
  return null
}
