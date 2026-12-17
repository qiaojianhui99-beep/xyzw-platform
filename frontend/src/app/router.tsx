import { createBrowserRouter } from 'react-router'
import { AdminRoute } from '../components/AdminRoute'
import { AppLayout } from '../components/layout/AppLayout'
import { ProtectedRoute } from '../components/ProtectedRoute'
import { AdminUsersPage } from '../pages/admin/AdminUsersPage'
import { AuditLogsPage } from '../pages/admin/AuditLogsPage'
import { LoginPage } from '../pages/auth/LoginPage'
import { DashboardPage } from '../pages/dashboard/DashboardPage'
import { SettingsPage } from '../pages/settings/SettingsPage'
import { RunDetailPage } from '../pages/tasks/RunDetailPage'
import { RunsPage } from '../pages/tasks/RunsPage'
import { SchedulesPage } from '../pages/tasks/SchedulesPage'
import { TemplatesPage } from '../pages/tasks/TemplatesPage'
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
          { path: 'tasks/templates', element: <TemplatesPage /> },
          { path: 'tasks/schedules', element: <SchedulesPage /> },
          { path: 'tasks/runs', element: <RunsPage /> },
          { path: 'tasks/runs/:runId', element: <RunDetailPage /> },
          { path: 'settings', element: <SettingsPage /> },
          {
            path: 'admin',
            element: <AdminRoute />,
            children: [
              { path: 'audit-logs', element: <AuditLogsPage /> },
              { path: 'users', element: <AdminUsersPage /> },
            ],
          },
        ],
      },
    ],
  },
  { path: '/login', element: <LoginPage /> },
])
