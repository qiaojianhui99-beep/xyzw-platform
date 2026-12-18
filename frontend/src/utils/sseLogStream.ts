import type { TaskLog } from '../api/tasks'

/** 单个 SSE 事件（解析自 text/event-stream 文本块）。 */
export interface SseEvent {
  id?: string
  event?: string
  data: string
}

/**
 * 增量 SSE 解析器（纯逻辑，便于单测）：
 * 支持任意分块（跨 chunk 的行/字段）、注释行（:）、多行 data、event/id 字段与空行派发。
 */
export class SseLogParser {
  private buffer = ''
  private eventName = ''
  private eventId: string | undefined
  private dataLines: string[] = []

  feed(chunk: string): SseEvent[] {
    if (!chunk) return []
    this.buffer += chunk
    const events: SseEvent[] = []
    let newlineIndex = this.buffer.indexOf('\n')
    while (newlineIndex >= 0) {
      let line = this.buffer.slice(0, newlineIndex)
      this.buffer = this.buffer.slice(newlineIndex + 1)
      if (line.endsWith('\r')) {
        line = line.slice(0, -1)
      }
      this.processLine(line, events)
      newlineIndex = this.buffer.indexOf('\n')
    }
    return events
  }

  /** 流结束时派发残留字段。 */
  flush(): SseEvent[] {
    const events: SseEvent[] = []
    if (this.buffer.length > 0) {
      let line = this.buffer
      this.buffer = ''
      if (line.endsWith('\r')) line = line.slice(0, -1)
      this.processLine(line, events)
    }
    this.dispatch(events)
    return events
  }

  private processLine(line: string, events: SseEvent[]): void {
    if (line === '') {
      this.dispatch(events)
      return
    }
    if (line.startsWith(':')) {
      return
    }
    const colon = line.indexOf(':')
    const field = colon === -1 ? line : line.slice(0, colon)
    let value = colon === -1 ? '' : line.slice(colon + 1)
    if (value.startsWith(' ')) value = value.slice(1)
    if (field === 'event') {
      this.eventName = value
    } else if (field === 'id') {
      this.eventId = value
    } else if (field === 'data') {
      this.dataLines.push(value)
    }
  }

  private dispatch(events: SseEvent[]): void {
    if (this.dataLines.length > 0) {
      const event: SseEvent = { data: this.dataLines.join('\n') }
      if (this.eventName) event.event = this.eventName
      if (this.eventId !== undefined) event.id = this.eventId
      events.push(event)
    }
    this.eventName = ''
    this.eventId = undefined
    this.dataLines = []
  }
}

/** 将 SSE 事件解析为 TaskLog；非 log 事件、空行心跳或畸形 JSON 返回 null（静默忽略）。 */
export function parseLogEvent(event: SseEvent): TaskLog | null {
  if (event.event && event.event !== 'log') return null
  if (!event.data || !event.data.trim()) return null
  let parsed: unknown
  try {
    parsed = JSON.parse(event.data)
  } catch {
    return null
  }
  if (!parsed || typeof parsed !== 'object') return null
  const record = parsed as Record<string, unknown>
  const seq = typeof record.seq === 'number' ? record.seq : Number(record.seq)
  if (!Number.isFinite(seq) || seq <= 0) return null
  const log: Record<string, unknown> = {
    seq,
    level: typeof record.level === 'string' ? record.level : 'INFO',
    message: typeof record.message === 'string' ? record.message : '',
  }
  if (typeof record.id === 'number') log.id = record.id
  if (typeof record.createdAt === 'string') log.createdAt = record.createdAt
  return log as unknown as TaskLog
}

export type StreamEndReason = 'closed' | 'aborted' | 'fallback'

export interface StreamRunLogsParams {
  runId: string
  /** 已收到的最大 seq；重连时作为 Last-Event-ID 请求头，不放入 URL。 */
  afterSeq: number
  token: string | null
  signal: AbortSignal
  onLogs: (logs: TaskLog[]) => void
  /** SSE 200 text/event-stream 连接建立后触发，供 UI 从连接中切换为实时 SSE。 */
  onOpen?: () => void
  /** 测试注入；默认使用全局 fetch。 */
  fetchImpl?: typeof fetch
}

/**
 * 以流式 fetch 消费 Run 日志 SSE（Bearer 头鉴权，不使用 EventSource，Token 不进 URL）。
 * 返回：
 * - closed：连接正常结束/中途断开（调用方可带 Last-Event-ID 重连补齐）；
 * - aborted：调用方主动取消；
 * - fallback：接口不可用/非 SSE/网络失败（调用方降级为 2 秒轮询）。
 */
export async function streamRunLogs(params: StreamRunLogsParams): Promise<StreamEndReason> {
  const { runId, afterSeq, token, signal, onLogs, onOpen } = params
  const fetchImpl = params.fetchImpl ?? fetch
  const headers: Record<string, string> = { Accept: 'text/event-stream' }
  if (token) headers.Authorization = `Bearer ${token}`
  if (afterSeq > 0) headers['Last-Event-ID'] = String(afterSeq)

  let response: Response
  try {
    response = await fetchImpl(`/api/v1/task-runs/${encodeURIComponent(runId)}/events`, {
      method: 'GET',
      headers,
      signal,
      cache: 'no-store',
    })
  } catch {
    return signal.aborted ? 'aborted' : 'fallback'
  }
  if (signal.aborted) return 'aborted'
  if (!response.ok || !response.body) return 'fallback'
  const contentType = response.headers.get('content-type') ?? ''
  if (!contentType.toLowerCase().includes('text/event-stream')) return 'fallback'

  onOpen?.()

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  const parser = new SseLogParser()

  const deliver = (events: SseEvent[]) => {
    const logs: TaskLog[] = []
    for (const event of events) {
      const log = parseLogEvent(event)
      if (log) logs.push(log)
    }
    if (logs.length > 0) onLogs(logs)
  }

  try {
    while (true) {
      const { value, done } = await reader.read()
      if (signal.aborted) {
        await cancelQuietly(reader)
        return 'aborted'
      }
      if (done) break
      if (value && value.length > 0) {
        deliver(parser.feed(decoder.decode(value, { stream: true })))
      }
    }
    const tail = decoder.decode()
    if (tail) deliver(parser.feed(tail))
    deliver(parser.flush())
    return signal.aborted ? 'aborted' : 'closed'
  } catch {
    if (signal.aborted) return 'aborted'
    await cancelQuietly(reader)
    return 'closed'
  }
}

async function cancelQuietly(reader: ReadableStreamDefaultReader<Uint8Array>): Promise<void> {
  try {
    await reader.cancel()
  } catch {
    // 已关闭
  }
}
