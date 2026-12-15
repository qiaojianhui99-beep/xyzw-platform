import { QueryClient } from '@tanstack/react-query'

/**
 * 全局 QueryClient 实例：401 处理集中在 request.ts 单一入口，避免双重刷新。
 */
export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      retry: false,
      refetchOnWindowFocus: false,
    },
  },
})
