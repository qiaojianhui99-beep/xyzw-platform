import { beforeEach, describe, expect, it } from 'vitest'
import { useAuthStore } from '../stores/authStore'

describe('authStore', () => {
  beforeEach(() => {
    useAuthStore.getState().clearAuth()
    useAuthStore.setState({ authStatus: 'initializing' })
  })

  it('初始状态为 initializing 且无 Token', () => {
    const s = useAuthStore.getState()
    expect(s.authStatus).toBe('initializing')
    expect(s.accessToken).toBeNull()
    expect(s.currentUser).toBeNull()
  })

  it('setAuth 进入 authenticated 并按 expiresIn 计算过期时间', () => {
    const before = Date.now()
    useAuthStore.getState().setAuth({
      accessToken: 'test-token',
      expiresIn: 900,
      user: { userId: 'u1', username: 'abc', roles: ['ROLE_USER'] },
    })
    const s = useAuthStore.getState()
    expect(s.authStatus).toBe('authenticated')
    expect(s.accessToken).toBe('test-token')
    expect(s.currentUser?.username).toBe('abc')
    expect(s.expiresAt).toBeGreaterThanOrEqual(before + 900 * 1000)
  })

  it('clearAuth 回到 unauthenticated 且清空敏感字段', () => {
    useAuthStore.getState().setAuth({
      accessToken: 't',
      expiresIn: 60,
      user: { userId: 'u1', username: 'abc', roles: [] },
    })
    useAuthStore.getState().clearAuth()
    const s = useAuthStore.getState()
    expect(s.authStatus).toBe('unauthenticated')
    expect(s.accessToken).toBeNull()
    expect(s.expiresAt).toBeNull()
    expect(s.currentUser).toBeNull()
  })
})
