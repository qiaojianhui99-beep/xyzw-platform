import { App as AntdApp, ConfigProvider, theme as antdTheme } from 'antd'
import zhCN from 'antd/locale/zh_CN'
import { QueryClientProvider } from '@tanstack/react-query'
import { RouterProvider } from 'react-router'
import { queryClient } from './queryClient'
import { router } from './router'
import { useUiStore } from '../stores/uiStore'

/** 全局 Provider 编排：Query → antd 双主题/中文 → 路由。 */
export function AppProviders() {
  const themeMode = useUiStore((s) => s.themeMode)
  const isDark = themeMode === 'dark'

  return (
    <QueryClientProvider client={queryClient}>
      <ConfigProvider
        locale={zhCN}
        theme={{
          algorithm: isDark ? antdTheme.darkAlgorithm : antdTheme.defaultAlgorithm,
          token: {
            colorPrimary: isDark ? '#3b63e0' : '#2b54d4',
            colorBgLayout: isDark ? '#0d0f13' : '#e9edf2',
            colorBgContainer: isDark ? '#181c24' : '#ffffff',
            colorBgElevated: isDark ? '#222833' : '#ffffff',
            colorBorderSecondary: isDark ? '#2c333f' : '#d8dee7',
            borderRadius: 8,
            fontFamily:
              "-apple-system, BlinkMacSystemFont, 'SF Pro Display', 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei', sans-serif",
          },
        }}
      >
        <AntdApp>
          <RouterProvider router={router} />
        </AntdApp>
      </ConfigProvider>
    </QueryClientProvider>
  )
}
