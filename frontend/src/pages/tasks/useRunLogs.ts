import { useEffect, useState } from 'react'
import { tasksApi, type TaskLog } from '../../api/tasks'
import { IncrementalLogPoller, MAX_LOG_ENTRIES } from '../../utils/logBuffer'

const LOG_POLL_INTERVAL_MS = 2000
const LOG_BATCH_LIMIT = 200

/**
 * Run 日志增量轮询 Hook：
 * - 每 2 秒以 afterSeq 拉取增量；
 * - document.hidden 时暂停轮询，标签页重新可见时立即补拉一次；
 * - 组件卸载或 runId 变化时停止并丢弃迟到响应，内存最多保留 1000 条。
 */
export function useRunLogs(runId: string | undefined): TaskLog[] {
  const [logs, setLogs] = useState<TaskLog[]>([])

  useEffect(() => {
    if (!runId) return

    const poller = new IncrementalLogPoller({
      fetchLogs: (afterSeq) => tasksApi.listRunLogs(runId, afterSeq, LOG_BATCH_LIMIT),
      onUpdate: (next) => setLogs(next),
      isHidden: () => document.hidden,
      maxEntries: MAX_LOG_ENTRIES,
    })

    const poll = () => {
      void poller.pollOnce().catch(() => {
        // 轮询失败静默忽略，Run 详情查询负责展示错误状态；下一次定时轮询自动重试。
      })
    }

    poll()
    const timer = window.setInterval(poll, LOG_POLL_INTERVAL_MS)
    const onVisibilityChange = () => {
      if (!document.hidden) poll()
    }
    document.addEventListener('visibilitychange', onVisibilityChange)

    return () => {
      poller.stop()
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', onVisibilityChange)
    }
  }, [runId])

  return logs
}
