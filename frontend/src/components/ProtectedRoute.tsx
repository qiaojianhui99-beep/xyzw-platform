import { useEffect, useRef } from 'react'
import { Navigate, Outlet, useLocation } from 'react-router'
import { Spin } from 'antd'
import { useAuthStore } from '../stores/authStore'
import { ensureSession } from '../utils/request'

/**
 * 路由守卫：initializing 时经 ensureSession 恢复会话，完成后由 authStatus
 * 决定放行或跳登录；刷新请求与 401 拦截器共享单飞逻辑。
 */
export function ProtectedRoute() {
  const authStatus = useAuthStore((s) => s.authStatus)
  const location = useLocation()
  const bootstrapped = useRef(false)

  useEffect(() => {
    if (authStatus !== 'initializing' || bootstrapped.current) return
    bootstrapped.current = true
    void ensureSession()
  }, [authStatus])

  if (authStatus === 'authenticated') {
    return <Outlet />
  }
  if (authStatus === 'unauthenticated') {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />
  }
  return (
    <div style={{ display: 'grid', placeItems: 'center', minHeight: '100vh' }}>
      <Spin description="会话检测中…" />
    </div>
  )
}
