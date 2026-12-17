import { createBrowserRouter } from 'react-router'
import { AdminRoute } from '../components/AdminRoute'
import { ModulePlaceholderPage } from '../components/common/ModulePlaceholderPage'
import { AppLayout } from '../components/layout/AppLayout'
import { ProtectedRoute } from '../components/ProtectedRoute'
import { LoginPage } from '../pages/auth/LoginPage'
import { DashboardPage } from '../pages/dashboard/DashboardPage'
import { TokensPage } from '../pages/tokens/TokensPage'

/** Phase 4 路由表：/login 公开，其余经 ProtectedRoute + AppLayout，管理端经 AdminRoute 守卫。 */
export const router = createBrowserRouter([
  {
    path: '/',
    element: <ProtectedRoute />,
    children: [
      {
        element: <AppLayout />,
        children: [
          { index: true, element: <DashboardPage /> },
          { path: 'tokens', element: <TokensPage /> },
          {
            path: 'tasks/templates',
            element: (
              <ModulePlaceholderPage
                title="任务模板"
                stage="Phase 4 · T4"
                description="任务模板 CRUD 页面将在下一批 T4 落地"
              />
            ),
          },
          {
            path: 'tasks/schedules',
            element: (
              <ModulePlaceholderPage
                title="定时计划"
                stage="Phase 4 · T4"
                description="定时计划 CRUD、cron 校验与启停页面将在下一批 T4 落地"
              />
            ),
          },
          {
            path: 'tasks/runs',
            element: (
              <ModulePlaceholderPage
                title="执行记录与日志"
                stage="Phase 4 · T5"
                description="Run 时间线、取消操作与日志增量轮询页面将在下一批 T5 落地"
              />
            ),
          },
          {
            path: 'settings',
            element: (
              <ModulePlaceholderPage
                title="个人设置与云同步"
                stage="Phase 4 · T6"
                description="个人偏好云同步（user_storage 乐观锁）页面将在下一批 T6 落地；右上角用户菜单已支持修改密码"
              />
            ),
          },
          {
            path: 'admin',
            element: <AdminRoute />,
            children: [
              {
                path: 'audit-logs',
                element: (
                  <ModulePlaceholderPage
                    title="管理员审计日志"
                    stage="Phase 4 · T6"
                    description="审计日志筛选与分页查询页面将在下一批 T6 落地"
                  />
                ),
              },
              {
                path: 'users',
                element: (
                  <ModulePlaceholderPage
                    title="用户会话管控"
                    stage="Phase 4 · T6"
                    description="管理员强制下线踢人页面将在下一批 T6 落地"
                  />
                ),
              },
            ],
          },
        ],
      },
    ],
  },
  { path: '/login', element: <LoginPage /> },
])
