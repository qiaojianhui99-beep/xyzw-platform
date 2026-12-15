import { create } from 'zustand'

/** 会话状态机：initializing（启动检测中）→ authenticated / unauthenticated */
export type AuthStatus = 'initializing' | 'authenticated' | 'unauthenticated'

export interface CurrentUser {
  userId: string
  username: string
  displayName?: string | null
  roles: string[]
}

export interface AuthPayload {
  accessToken: string
  expiresIn: number
  user: CurrentUser
}

interface AuthState {
  authStatus: AuthStatus
  accessToken: string | null
  expiresAt: number | null
  currentUser: CurrentUser | null
  setAuth: (payload: AuthPayload) => void
  clearAuth: () => void
  setAuthStatus: (status: AuthStatus) => void
}

/**
 * 仅内存保存 Access Token（禁止 persist 中间件，localStorage/IndexedDB 不落平台 Token）。
 */
export const useAuthStore = create<AuthState>((set) => ({
  authStatus: 'initializing',
  accessToken: null,
  expiresAt: null,
  currentUser: null,
  setAuth: ({ accessToken, expiresIn, user }) =>
    set({
      authStatus: 'authenticated',
      accessToken,
      expiresAt: Date.now() + expiresIn * 1000,
      currentUser: user,
    }),
  clearAuth: () =>
    set({ authStatus: 'unauthenticated', accessToken: null, expiresAt: null, currentUser: null }),
  setAuthStatus: (authStatus) => set({ authStatus }),
}))
