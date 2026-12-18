import { describe, expect, it, vi } from 'vitest'
import type { TaskLog } from '../api/tasks'
import { SseLogParser, parseLogEvent, streamRunLogs } from './sseLogStream'

function encode(text: string): Uint8Array {
  return new TextEncoder().encode(text)
}

function sseBody(logs: Array<Record<string, unknown>>, extra = ''): string {
  return (
    ':stream-open\n\n' +
    extra +
    logs
      .map(
        (log) =>
          `event:log\nid:${log.seq}\ndata:${JSON.stringify(log)}\n\n`,
      )
      .join('')
  )
}

describe('SseLogParser', () => {
  it('parses chunk-split events, comments, multiline data and ignores blank heartbeats', () => {
    const parser = new SseLogParser()
    const events = [
      ...parser.feed(':stream-open\n\nevent:log\nid:1\ndata:{"seq":1,'),
      ...parser.feed('"level":"INFO","message":"a"}\n\ndata:{"seq":2,'),
      ...parser.feed('"level":"WARN","message":"b"}\n\n:heartbeat\n\nevent:log\ndata:line1\ndata:line2\n\n'),
    ]
    const logs: TaskLog[] = []
    for (const event of events) {
      const log = parseLogEvent(event)
      if (log) logs.push(log)
    }
    expect(logs.map((l) => l.seq)).toEqual([1, 2])
    expect(logs[0].message).toBe('a')
    expect(logs[1].level).toBe('WARN')
    const multiline = events.find((e) => e.data.startsWith('line1'))
    expect(multiline?.data).toBe('line1\nline2')
  })

  it('ignores non-log events, malformed JSON and invalid seq', () => {
    expect(parseLogEvent({ event: 'ping', data: '{}' })).toBeNull()
    expect(parseLogEvent({ event: 'log', data: 'not-json' })).toBeNull()
    expect(parseLogEvent({ event: 'log', data: '{"seq":0}' })).toBeNull()
    expect(
      parseLogEvent({ event: 'log', data: '{"id":7,"seq":3,"level":"INFO","message":"ok","createdAt":"t"}' }),
    ).toEqual({ id: 7, seq: 3, level: 'INFO', message: 'ok', createdAt: 't' })
  })
})

describe('streamRunLogs', () => {
  it('sends Bearer token and Last-Event-ID headers and parses streamed logs', async () => {
    const mockFetch = vi.fn(async () =>
      new Response(
        new ReadableStream({
          start(controller) {
            controller.enqueue(encode(':stream-open\n\nevent:log\nid:2\ndata:{"seq":2,"level":"INFO","message":"line-2"}\n\n'))
            controller.enqueue(encode('event:log\nid:3\ndata:{"seq":3,"level":"WARN","message":"line-3"}\n\n'))
            controller.close()
          },
        }),
        { status: 200, headers: { 'content-type': 'text/event-stream' } },
      ),
    )
    const received: TaskLog[] = []
    const onOpen = vi.fn()
    const controller = new AbortController()
    const reason = await streamRunLogs({
      runId: 'run-1',
      afterSeq: 1,
      token: 'access-token-1',
      signal: controller.signal,
      onOpen,
      onLogs: (logs) => received.push(...logs),
      fetchImpl: mockFetch as unknown as typeof fetch,
    })
    expect(reason).toBe('closed')
    expect(onOpen).toHaveBeenCalledTimes(1)
    expect(received.map((l) => l.seq)).toEqual([2, 3])
    expect(received[1].message).toBe('line-3')
    const [url, init] = mockFetch.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toBe('/api/v1/task-runs/run-1/events')
    expect(url).not.toContain('token')
    const headers = init.headers as Record<string, string>
    expect(headers.Authorization).toBe('Bearer access-token-1')
    expect(headers['Last-Event-ID']).toBe('1')
  })

  it('omits Last-Event-ID on the first connection and does not put token in URL', async () => {
    const mockFetch = vi.fn(async () =>
      new Response(sseBody([{ seq: 1, level: 'INFO', message: 'line-1' }]), {
        status: 200,
        headers: { 'content-type': 'text/event-stream;charset=UTF-8' },
      }),
    )
    const controller = new AbortController()
    await streamRunLogs({
      runId: 'run-2',
      afterSeq: 0,
      token: 'secret-token',
      signal: controller.signal,
      onLogs: () => undefined,
      fetchImpl: mockFetch as unknown as typeof fetch,
    })
    const [url, init] = mockFetch.mock.calls[0] as unknown as [string, RequestInit]
    expect(url).toBe('/api/v1/task-runs/run-2/events')
    const headers = init.headers as Record<string, string>
    expect(headers['Last-Event-ID']).toBeUndefined()
    expect(headers.Authorization).toBe('Bearer secret-token')
  })

  it('falls back on non-SSE response, HTTP error or network failure', async () => {
    const signal = new AbortController().signal
    const htmlFetch = vi.fn(async () =>
      new Response('<html></html>', { status: 200, headers: { 'content-type': 'text/html' } }),
    ) as unknown as typeof fetch
    expect(
      await streamRunLogs({ runId: 'r', afterSeq: 0, token: 't', signal, onLogs: () => undefined, fetchImpl: htmlFetch }),
    ).toBe('fallback')

    const errorFetch = vi.fn(async () =>
      new Response('{"code":"NOT_FOUND"}', { status: 404, headers: { 'content-type': 'application/json' } }),
    ) as unknown as typeof fetch
    expect(
      await streamRunLogs({ runId: 'r', afterSeq: 0, token: 't', signal, onLogs: () => undefined, fetchImpl: errorFetch }),
    ).toBe('fallback')

    const networkFetch = vi.fn(async () => {
      throw new Error('network down')
    }) as unknown as typeof fetch
    expect(
      await streamRunLogs({ runId: 'r', afterSeq: 0, token: 't', signal, onLogs: () => undefined, fetchImpl: networkFetch }),
    ).toBe('fallback')
  })

  it('reports aborted when cancelled before or during the stream', async () => {
    const preAborted = new AbortController()
    preAborted.abort()
    const fetchImpl = vi.fn(async () => {
      throw new DOMException('Aborted', 'AbortError')
    }) as unknown as typeof fetch
    expect(
      await streamRunLogs({
        runId: 'r',
        afterSeq: 0,
        token: 't',
        signal: preAborted.signal,
        onLogs: () => undefined,
        fetchImpl,
      }),
    ).toBe('aborted')
  })
})
