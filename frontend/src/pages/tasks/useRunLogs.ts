import { useEffect, useState } from 'react'
import { tasksApi, type TaskLog } from '../../api/tasks'
import { useAuthStore } from '../../stores/authStore'
import { IncrementalLogPoller, MAX_LOG_ENTRIES, latestLogSeq, mergeLogs } from '../../utils/logBuffer'
import { streamRunLogs } from '../../utils/sseLogStream'

const LOG_POLL_INTERVAL_MS = 2000
const LOG_BATCH_LIMIT = 200
const STREAM_RECONNECT_BASE_MS = 1000
const STREAM_RECONNECT_MAX_MS = 5000

export type RunLogMode = 'none' | 'connecting' | 'stream' | 'poll' | 'hidden'

export interface RunLogsResult {
  logs: TaskLog[]
  mode: RunLogMode
}

export interface RunLogModeDisplay {
  label: string
  color: 'success' | 'processing' | 'warning' | 'default'
  spinning: boolean
}

/** 将内部日志传输模式映射为 RunDetailPage 展示标签。 */
export function describeRunLogMode(mode: RunLogMode): RunLogModeDisplay {
  switch (mode) {
    case 'stream':
      return { label: '实时 SSE', color: 'success', spinning: false }
    case 'poll':
      return { label: '轮询降级（2 秒）', color: 'warning', spinning: true }
    case 'connecting':
      return { label: '连接中', color: 'processing', spinning: true }
    case 'hidden':
      return { label: '已暂停', color: 'default', spinning: false }
    case 'none':
    default:
      return { label: '未连接', color: 'default', spinning: false }
  }
}

/**
 * Run 日志 Hook（Phase 5 P5-4 + Phase 7 P7-2C）：
 * - 优先走 Bearer 流式 fetch 订阅 SSE（Last-Event-ID 断线重连补齐，seq 去重）；
 * - 接口不可用/非 SSE/网络失败时自动降级为 2 秒增量轮询，SSE 收到的最新 seq 作为起点；
 * - document.hidden 时停止 SSE/轮询并切为 hidden 状态，标签页重新可见时按已收 seq 恢复；
 * - 内存最多保留 1000 条日志，并暴露当前传输模式供 UI 展示。
 */
export function useRunLogs(runId: string | undefined): RunLogsResult {
  const [snapshot, setSnapshot] = useState<{
    runId?: string
    logs: TaskLog[]
    mode: RunLogMode
  }>({ logs: [], mode: 'none' })

  useEffect(() => {
    if (!runId) return

    let disposed = false
    let currentLogs: TaskLog[] = []
    let controller: AbortController | null = null
    let reconnectTimer: number | null = null
    let pollTimer: number | null = null
    let poller: IncrementalLogPoller | null = null
    let mode: RunLogMode = 'none'
    let reconnectAttempts = 0

    const publish = (nextMode: RunLogMode = mode) => {
      if (disposed) return
      mode = nextMode
      setSnapshot({ runId, logs: currentLogs, mode: nextMode })
    }

    const applyIncoming = (incoming: TaskLog[]) => {
      if (disposed) return
      currentLogs = mergeLogs(currentLogs, incoming, MAX_LOG_ENTRIES)
      setSnapshot({ runId, logs: currentLogs, mode })
    }

    const stopStream = () => {
      if (controller) {
        controller.abort()
        controller = null
      }
      if (reconnectTimer !== null) {
        window.clearTimeout(reconnectTimer)
        reconnectTimer = null
      }
    }

    const stopPoll = () => {
      if (pollTimer !== null) {
        window.clearInterval(pollTimer)
        pollTimer = null
      }
      poller?.stop()
      poller = null
    }

    const stopAll = (nextMode: RunLogMode = 'none') => {
      stopStream()
      stopPoll()
      publish(nextMode)
    }

    const startPoll = () => {
      if (disposed) return
      stopStream()
      stopPoll()
      publish('poll')
      const activePoller = new IncrementalLogPoller({
        fetchLogs: (afterSeq) => tasksApi.listRunLogs(runId, afterSeq, LOG_BATCH_LIMIT),
        onUpdate: (next) => {
          if (disposed) return
          currentLogs = next
          setSnapshot({ runId, logs: next, mode: 'poll' })
        },
        isHidden: () => document.hidden,
        maxEntries: MAX_LOG_ENTRIES,
        initialLogs: currentLogs,
      })
      poller = activePoller
      const poll = () => {
        void activePoller.pollOnce().catch(() => {
          // 轮询失败静默忽略，Run 详情查询负责展示错误状态；下一次定时轮询自动重试。
        })
      }
      if (!document.hidden) poll()
      pollTimer = window.setInterval(poll, LOG_POLL_INTERVAL_MS)
    }

    const connectStream = async () => {
      if (disposed || (mode !== 'connecting' && mode !== 'stream')) return
      stopPoll()
      publish('connecting')
      const activeController = new AbortController()
      controller = activeController
      const token = useAuthStore.getState().accessToken
      const reason = await streamRunLogs({
        runId,
        afterSeq: latestLogSeq(currentLogs),
        token,
        signal: activeController.signal,
        onOpen: () => {
          if (!disposed && !activeController.signal.aborted && mode === 'connecting') {
            reconnectAttempts = 0
            publish('stream')
          }
        },
        onLogs: applyIncoming,
      })
      if (controller === activeController) controller = null
      if (disposed || activeController.signal.aborted || (mode !== 'connecting' && mode !== 'stream')) {
        return
      }
      if (reason === 'fallback') {
        startPoll()
        return
      }
      publish('connecting')
      reconnectAttempts += 1
      const delay = Math.min(
        STREAM_RECONNECT_BASE_MS * Math.min(reconnectAttempts, 5),
        STREAM_RECONNECT_MAX_MS,
      )
      reconnectTimer = window.setTimeout(() => {
        reconnectTimer = null
        if (!disposed && !document.hidden) void connectStream()
      }, delay)
    }

    const start = () => {
      if (disposed) return
      stopStream()
      stopPoll()
      reconnectAttempts = 0
      if (document.hidden) {
        publish('hidden')
        return
      }
      publish('connecting')
      void connectStream()
    }

    const onVisibilityChange = () => {
      if (document.hidden) {
        stopAll('hidden')
      } else {
        start()
      }
    }

    document.addEventListener('visibilitychange', onVisibilityChange)
    start()

    return () => {
      disposed = true
      document.removeEventListener('visibilitychange', onVisibilityChange)
      stopStream()
      stopPoll()
    }
  }, [runId])

  if (!runId || snapshot.runId !== runId) {
    return { logs: [], mode: runId ? 'connecting' : 'none' }
  }
  return { logs: snapshot.logs, mode: snapshot.mode }
}
