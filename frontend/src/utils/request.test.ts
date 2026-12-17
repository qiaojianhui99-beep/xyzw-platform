import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { AxiosError, type AxiosAdapter, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import type { AuthPayload } from '../stores/authStore'

// request.ts 在会话失效时动态 import 路由并跳转 /login；
// node 环境无法加载真实 router（createBrowserRouter 依赖 window.history），这里替身。
const { navigateMock } = vi.hoisted(() => ({ navigateMock: vi.fn() }))

vi.mock('../app/router', () => ({
  router: { navigate: navigateMock } as unknown as typeof import('../app/router').router,
}))

import { http, refreshClient } from './request'
import { useAuthStore } from '../stores/authStore'

type ResponderResult = { status: number; body: unknown }
type Responder = (config: InternalAxiosRequestConfig) => ResponderResult | Promise<ResponderResult>

// 与 axios 内置适配器一致：非 2xx 由适配器负责 settle 为 rejection
function useAdapter(client: typeof http, responder: Responder | null): void {
  client.defaults.adapter = responder
    ? (async (config: InternalAxiosRequestConfig): Promise<AxiosResponse> => {
        const { status, body } = await responder(config)
        const response = {
          data: body,
          status,
          statusText: String(status),
          headers: {},
          config,
        } as AxiosResponse
        if (status < 200 || status >= 300) {
          throw new AxiosError(
            'Request failed with status code ' + status,
            status >= 400 ? AxiosError.ERR_BAD_REQUEST : AxiosError.ERR_BAD_RESPONSE,
            config,
            undefined,
            response,
          )
        }
        return response
      }) as AxiosAdapter
    : undefined
}

function payload(token: string): AuthPayload {
  return {
    accessToken: token,
    expiresIn: 900,
    user: { userId: 'u1', username: 'abc', displayName: null, roles: ['ROLE_USER'] },
  }
}

function ok(body: unknown) {
  return { status: 200, body: { code: 'OK', message: 'ok', data: body } }
}

function sentAuth(config: InternalAxiosRequestConfig): string | null {
  const headers = config.headers as unknown as {
    get?: (name: string) => unknown
    Authorization?: unknown
  }
  const value = typeof headers.get === 'function' ? headers.get('Authorization') : headers.Authorization
  return typeof value === 'string' ? value : null
}

describe('request 拦截器行为锁定', () => {
  beforeEach(() => {
    vi.stubGlobal('document', { cookie: 'XSRF-TOKEN=stub' })
    useAuthStore.getState().clearAuth()
    useAuthStore.setState({ authStatus: 'initializing' })
    navigateMock.mockClear()
    useAdapter(http, null)
    useAdapter(refreshClient, null)
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('401 AUTH_ACCESS_EXPIRED 触发单次刷新并以新 Token 重试', async () => {
    const calls: string[] = []
    useAdapter(http, (config) => {
      calls.push(`api:${sentAuth(config) ?? '-'}`)
      if (calls.length === 1) {
        return { status: 401, body: { code: 'AUTH_ACCESS_EXPIRED' } }
      }
      return ok({ done: true })
    })
    useAdapter(refreshClient, (config) => {
      calls.push(`refresh:${String(config.method)}:${String(config.url)}`)
      return ok(payload('token-2'))
    })
    useAuthStore.getState().setAuth(payload('token-1'))

    const result = await http.get('/things')

    expect(result.data.data).toEqual({ done: true })
    expect(calls).toEqual([
      'api:Bearer token-1',
      'refresh:post:/auth/refresh',
      'api:Bearer token-2',
    ])
    expect(useAuthStore.getState().accessToken).toBe('token-2')
    expect(navigateMock).not.toHaveBeenCalled()
  })

  it('并发 401 共享同一次刷新（单飞，不放大请求）', async () => {

    const attempts = new Map<string, number>()
    useAdapter(http, (config) => {
      const key = String(config.url)
      const n = (attempts.get(key) ?? 0) + 1
      attempts.set(key, n)
      if (n === 1) {
        return { status: 401, body: { code: 'AUTH_ACCESS_EXPIRED' } }
      }
      return ok({ key })
    })

    let refreshCalls = 0
    useAdapter(refreshClient, async () => {
      refreshCalls += 1
      // 延迟一个宏任务，确保第二个 401 已先进入单飞队列
      await new Promise((resolve) => setTimeout(resolve, 0))
      return ok(payload('token-2'))
    })
    useAuthStore.getState().setAuth(payload('token-1'))

    const [a, b] = await Promise.all([http.get('/a'), http.get('/b')])

    expect(a.data.data).toEqual({ key: '/a' })
    expect(b.data.data).toEqual({ key: '/b' })
    expect(refreshCalls).toBe(1)
    expect(attempts.get('/a')).toBe(2)
    expect(attempts.get('/b')).toBe(2)
  })

  it('401 AUTH_SESSION_REVOKED 不刷新，直接清会话并跳转 /login', async () => {
    let refreshCalls = 0
    useAdapter(http, () => ({ status: 401, body: { code: 'AUTH_SESSION_REVOKED' } }))
    useAdapter(refreshClient, () => {
      refreshCalls += 1
      return ok(payload('token-2'))
    })
    useAuthStore.getState().setAuth(payload('token-1'))

    await expect(http.get('/things')).rejects.toMatchObject({ response: { status: 401 } })
    // redirectToLogin 经动态 import 跳转，异步落地
    await new Promise((resolve) => setTimeout(resolve, 0))

    expect(refreshCalls).toBe(0)
    expect(navigateMock).toHaveBeenCalledWith('/login', { replace: true })
    expect(useAuthStore.getState().authStatus).toBe('unauthenticated')
    expect(useAuthStore.getState().accessToken).toBeNull()
  })

  it('403 AUTH_CSRF_INVALID 换票后重试一次', async () => {
    const apiCalls: string[] = []
    useAdapter(http, (config) => {
      apiCalls.push(String(config.url))
      if (apiCalls.length === 1) {
        return { status: 403, body: { code: 'AUTH_CSRF_INVALID' } }
      }
      return ok({ done: true })
    })
    let csrfGets = 0
    useAdapter(refreshClient, (config) => {
      if (config.method === 'get') {
        csrfGets += 1
        return ok({})
      }
      throw new Error('unexpected refresh POST')
    })

    const result = await http.get('/things')

    expect(result.data.data).toEqual({ done: true })
    expect(apiCalls).toEqual(['/things', '/things'])
    expect(csrfGets).toBe(1)
    expect(navigateMock).not.toHaveBeenCalled()
  })

  it('403 AUTH_CSRF_INVALID 重试一次后仍失败则抛出，不循环换票', async () => {
    let apiCalls = 0
    useAdapter(http, () => {
      apiCalls += 1
      return { status: 403, body: { code: 'AUTH_CSRF_INVALID' } }
    })
    useAdapter(refreshClient, (config) => {
      if (config.method === 'get') return ok({})
      throw new Error('unexpected refresh POST')
    })

    await expect(http.get('/things')).rejects.toMatchObject({ response: { status: 403 } })

    expect(apiCalls).toBe(2)
  })

  it('403 AUTH_FORBIDDEN 不触发刷新也不跳转', async () => {
    let refreshCalls = 0
    useAdapter(http, () => ({ status: 403, body: { code: 'AUTH_FORBIDDEN' } }))
    useAdapter(refreshClient, () => {
      refreshCalls += 1
      return ok(payload('token-2'))
    })
    useAuthStore.getState().setAuth(payload('token-1'))

    await expect(http.get('/things')).rejects.toMatchObject({ response: { status: 403 } })

    expect(refreshCalls).toBe(0)
    expect(navigateMock).not.toHaveBeenCalled()
  })

  it('非 401/403 错误直接透传，不刷新', async () => {
    let refreshCalls = 0
    useAdapter(http, () => ({ status: 500, body: { code: 'INTERNAL_ERROR' } }))
    useAdapter(refreshClient, () => {
      refreshCalls += 1
      return ok(payload('token-2'))
    })
    useAuthStore.getState().setAuth(payload('token-1'))

    await expect(http.get('/things')).rejects.toMatchObject({ response: { status: 500 } })

    expect(refreshCalls).toBe(0)
  })
})