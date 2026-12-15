import { createBrowserRouter } from 'react-router'
import { ProtectedRoute } from '../components/ProtectedRoute'
import { LoginPage } from '../pages/auth/LoginPage'

/** T0 壳路由：/login 与受保护根路由（首页占位）。 */
export const router = createBrowserRouter([
  {
    path: '/',
    element: <ProtectedRoute />,
    children: [
      {
        index: true,
        element: (
          <div style={{ display: 'grid', placeItems: 'center', minHeight: '100vh' }}>
            <h1>xyzw-helper-v2 控制台</h1>
            <p>骨架已就绪，业务页面按 Phase 3+ 计划迁移。</p>
          </div>
        ),
      },
    ],
  },
  { path: '/login', element: <LoginPage /> },
])
