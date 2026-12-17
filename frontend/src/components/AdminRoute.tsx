import { Button, Result } from 'antd'
import { Outlet, useNavigate } from 'react-router'
import { useAuthStore } from '../stores/authStore'

/** 管理端路由守卫：非 ROLE_ADMIN 直接访问 /admin/* 时展示 403 提示，不发无权请求。 */
export function AdminRoute() {
  const roles = useAuthStore((s) => s.currentUser?.roles ?? [])
  const navigate = useNavigate()

  if (!roles.includes('ROLE_ADMIN')) {
    return (
      <Result
        status="403"
        title="无权访问管理端"
        subTitle="当前账号缺少管理员权限（ROLE_ADMIN），请联系系统管理员。"
        extra={
          <Button type="primary" onClick={() => navigate('/', { replace: true })}>
            返回控制台首页
          </Button>
        }
      />
    )
  }
  return <Outlet />
}
