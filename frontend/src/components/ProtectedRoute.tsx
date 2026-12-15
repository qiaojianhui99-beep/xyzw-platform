import { Navigate, Outlet, useLocation } from 'react-router'
import { Spin } from 'antd'
import { useAuthStore } from '../stores/authStore'

/**
 * 路由守卫（T0 简版）：T7 加入 ensureSession() bootstrap——
 * initializing 时触发 refresh 恢复会话，完成后由 authStatus 决定放行或跳登录。
 */
export function ProtectedRoute() {
  const authStatus = useAuthStore((s) => s.authStatus)
  const location = useLocation()

  if (authStatus === 'authenticated') {
    return <Outlet />
  }
  if (authStatus === 'unauthenticated') {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />
  }
  return (
    <div style={{ display: 'grid', placeItems: 'center', minHeight: '100vh' }}>
      <Spin tip="会话检测中…" />
    </div>
  )
}
