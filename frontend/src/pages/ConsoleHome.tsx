import { Button } from 'antd'
import { authApi } from '../api/auth'
import { broadcastAuth } from '../utils/request'
import { useAuthStore } from '../stores/authStore'

/** 首页占位：含登出动作，供 E2E 与日常退出使用（Phase 3 迁移后移除）。 */
export function ConsoleHome() {
  const clearAuth = useAuthStore((s) => s.clearAuth)
  const onLogout = async () => {
    try {
      await authApi.logout()
    } finally {
      broadcastAuth('logout')
      clearAuth()
    }
  }
  return (
    <div style={{ display: 'grid', placeItems: 'center', minHeight: '100vh' }}>
      <div style={{ textAlign: 'center' }}>
        <h1>xyzw-helper-v2 控制台</h1>
        <p>骨架已就绪，业务页面按 Phase 3+ 计划迁移。</p>
        <Button onClick={onLogout}>登出</Button>
      </div>
    </div>
  )
}
