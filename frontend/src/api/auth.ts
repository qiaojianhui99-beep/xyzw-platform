import { http, refreshClient, unwrap } from '../utils/request'
import type { CurrentUser } from '../stores/authStore'
import type { components } from '../types/api.gen'

export type RegisterPayload = components['schemas']['RegisterRequest']
export type RegisterResult = components['schemas']['RegisterResult']
export type LoginPayload = components['schemas']['LoginRequest']
export type PasswordChangePayload = components['schemas']['PasswordChangeRequest']

export interface LoginResult {
  accessToken: string
  expiresIn: number
  user: CurrentUser
}

export interface MeResult {
  userId: string
  username: string
  displayName?: string | null
  roles: string[]
}

/** 确保双提交 CSRF Cookie 存在：任何 /auth/** POST 之前调用（幂等）。 */
export async function ensureCsrf(): Promise<void> {
  if (!document.cookie.split('; ').some((c) => c.startsWith('XSRF-TOKEN='))) {
    await http.get('/auth/csrf')
  }
}

export const authApi = {
  register: async (payload: RegisterPayload): Promise<RegisterResult> => {
    await ensureCsrf()
    return unwrap<RegisterResult>(await http.post('/auth/register', payload))
  },
  login: async (payload: LoginPayload): Promise<LoginResult> => {
    await ensureCsrf()
    return unwrap<LoginResult>(await http.post('/auth/login', payload))
  },
  /** 无感刷新：走独立 refreshClient（Cookie + XSRF 头），不经 401 拦截器。 */
  refresh: async (): Promise<LoginResult> => {
    await ensureCsrf()
    return unwrap<LoginResult>(await refreshClient.post('/auth/refresh'))
  },
  logout: async (): Promise<void> => {
    await ensureCsrf()
    await http.post('/auth/logout')
  },
  me: async (): Promise<MeResult> => unwrap<MeResult>(await http.get('/users/me')),
  changePassword: async (payload: PasswordChangePayload): Promise<LoginResult> =>
    unwrap<LoginResult>(await http.post('/users/me/password', payload)),
}
