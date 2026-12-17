import axios, { AxiosError, type AxiosInstance, type InternalAxiosRequestConfig } from 'axios'
import { queryClient } from '../app/queryClient'
import { useAuthStore } from '../stores/authStore'
import type { AuthPayload } from '../stores/authStore'

/** 统一业务实例：Bearer 注入 + 401 单飞刷新（T7）。 */
export const http: AxiosInstance = axios.create({
  baseURL: '/api/v1',
  timeout: 15000,
  xsrfCookieName: 'XSRF-TOKEN',
  xsrfHeaderName: 'X-XSRF-TOKEN',
})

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

export function apiErrorMessage(error: unknown, fallback = '操作失败，请稍后重试'): string {
  if (error instanceof AxiosError && error.response?.data && typeof error.response.data === 'object') {
    const body = error.response.data as { message?: string; code?: string }
    if (typeof body.message === 'string' && body.message.trim()) return body.message
    if (typeof body.code === 'string' && body.code.trim()) return body.code
  }
  if (error instanceof Error && error.message) return error.message
  return fallback
}

/** 跨页签广播：登录/刷新广播新 token，登出广播 logout；本页签不处理自己的消息。 */
export const authBroadcast: BroadcastChannel | null =
  typeof BroadcastChannel === 'undefined'
    ? null
    : new BroadcastChannel('xyzw-auth')

if (authBroadcast) {
  authBroadcast.onmessage = (event) => {
    const { type, payload } = event.data ?? {}
    if (type === 'token' && payload) {
      useAuthStore.getState().setAuth(payload)
    } else if (type === 'logout') {
      useAuthStore.getState().clearAuth()
      queryClient.clear()
    }
  }
}

/** 登录/登出成功后由调用方广播给其他页签。 */
export function broadcastAuth(type: 'token' | 'logout', payload?: unknown): void {
  authBroadcast?.postMessage({ type, payload })
}

type RetryConfig = InternalAxiosRequestConfig & { __retried?: boolean; __csrfRetried?: boolean }

/** 同页签并发 401 与页面启动恢复共用一次刷新请求；跨页签由 Web Locks 串行。 */
let refreshInFlight: Promise<boolean> | null = null

function redirectToLogin(): void {
  useAuthStore.getState().clearAuth()
  queryClient.clear()
  // 动态引入避免 request → router → ProtectedRoute → api/auth → request 循环依赖
  void import('../app/router').then(({ router }) => router.navigate('/login', { replace: true }))
}

async function runRefresh(): Promise<boolean> {
  try {
    await ensureCsrfToken()
    const payload = unwrap<AuthPayload>(await refreshClient.post('/auth/refresh'))
    useAuthStore.getState().setAuth(payload)
    broadcastAuth('token', payload)
    return true
  } catch {
    return false
  }
}

/** 确保 XSRF-TOKEN Cookie 存在（幂等）；与 api/auth.ts 的 ensureCsrf 同一契约。 */
async function ensureCsrfToken(): Promise<void> {
  if (!document.cookie.split('; ').some((c) => c.startsWith('XSRF-TOKEN='))) {
    await refreshClient.get('/auth/csrf')
  }
}

/** 强制换新 CSRF Cookie（先清除旧 Cookie，再让服务端重新下发）。 */
async function renewCsrfToken(): Promise<void> {
  document.cookie = 'XSRF-TOKEN=; Max-Age=0; Path=/'
  await refreshClient.get('/auth/csrf')
}

/** 401 请求实际携带的 Bearer Token；用于判断其他页签是否已完成刷新。 */
function sentBearerToken(config: InternalAxiosRequestConfig): string | null {
  const header = config.headers.Authorization
  if (typeof header !== 'string' || !header.startsWith('Bearer ')) return null
  return header.slice('Bearer '.length)
}

async function executeRefresh(staleToken: string | null): Promise<boolean> {
  const current = useAuthStore.getState().accessToken
  if (staleToken && current && current !== staleToken) {
    return true
  }
  return runRefresh()
}

function refreshSession(staleToken: string | null): Promise<boolean> {
  if (refreshInFlight) return refreshInFlight
  const attempt = (async (): Promise<boolean> => {
    if (typeof navigator !== 'undefined' && navigator.locks) {
      return navigator.locks.request('xyzw-auth-refresh', () => executeRefresh(staleToken))
    }
    return executeRefresh(staleToken)
  })()
  refreshInFlight = attempt.finally(() => {
    refreshInFlight = null
  })
  return refreshInFlight
}

/** 页面启动时恢复会话；失败清空认证状态与 Query 缓存，由路由守卫跳转登录页。 */
export async function ensureSession(): Promise<boolean> {
  const { authStatus, accessToken } = useAuthStore.getState()
  if (authStatus === 'authenticated' && accessToken) return true
  const ok = await refreshSession(null)
  if (!ok) {
    useAuthStore.getState().clearAuth()
    queryClient.clear()
  }
  return ok
}

/** 仅 401 + AUTH_ACCESS_EXPIRED 触发刷新；会话类错误直接打回登录页（§4 错误码表）。 */
async function handle401(error: AxiosError, config: RetryConfig): Promise<never> {
  const code = apiErrorCode(error)
  if (code !== 'AUTH_ACCESS_EXPIRED' || config.__retried) {
    if (code === 'AUTH_REFRESH_INVALID' || code === 'AUTH_SESSION_REVOKED'
      || code === 'AUTH_UNAUTHENTICATED') {
      redirectToLogin()
    }
    throw error
  }
  config.__retried = true
  const staleToken = sentBearerToken(config) ?? useAuthStore.getState().accessToken
  const ok = await refreshSession(staleToken)
  if (!ok) {
    redirectToLogin()
    throw error
  }
  const token = useAuthStore.getState().accessToken
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return http.request(config) as never
}

// 业务请求统一从内存 Store 取最新 Access Token，刷新后无需逐个调用方手动改头。
http.interceptors.request.use((config) => {
  const token = useAuthStore.getState().accessToken
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(undefined, async (error: AxiosError) => {
  const config = error.config as RetryConfig | undefined
  if (!config) throw error
  if (error.response?.status === 403 && apiErrorCode(error) === 'AUTH_CSRF_INVALID'
    && !config.__csrfRetried) {
    config.__csrfRetried = true
    await renewCsrfToken()
    return http.request(config) as never
  }
  if (error.response?.status === 401) {
    return handle401(error, config)
  }
  throw error
})
