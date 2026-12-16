import { createBrowserRouter } from 'react-router'
import { ProtectedRoute } from '../components/ProtectedRoute'
import { LoginPage } from '../pages/auth/LoginPage'
import { ConsoleHome } from '../pages/ConsoleHome'

/** T0 壳路由：/login 与受保护根路由。 */
export const router = createBrowserRouter([
  {
    path: '/',
    element: <ProtectedRoute />,
    children: [
      {
        index: true,
        element: <ConsoleHome />,
      },
    ],
  },
  { path: '/login', element: <LoginPage /> },
])
