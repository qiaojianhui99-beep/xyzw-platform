import { CodeOutlined, CopyOutlined, HistoryOutlined } from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Alert, App, Button, Checkbox, Progress } from 'antd'
import { useEffect, useRef, useState } from 'react'
import { Link } from 'react-router'
import { useGamePreferences } from '../../stores/gamePreferences'
import { tasksApi, type TaskLog, type TaskRunDetail } from '../../api/tasks'
import { RunStatusTag } from '../../components/common/StatusTags'
import { formatDateTime } from '../../utils/format'
import { latestLogSeq, mergeLogs } from '../../utils/logBuffer'
import { apiErrorMessage } from '../../utils/request'
import { findGameTaskPreset } from '../../utils/taskHelpers'
import { AccountResults } from './AccountResults'
import { describeRunLogMode, useRunLogs } from './useRunLogs'

const formatLine = (l: TaskLog) => [formatDateTime(l.createdAt).slice(-8), l.level, l.message].join(' ')

// 任务结束后关闭实时连接，补齐最后一批消息。重新进入页面时也能读到历史日志。
async function readFinishedLogs(id: string, initial: TaskLog[], signal: AbortSignal) {
  let logs = initial
  while (!signal.aborted) {
    const after = latestLogSeq(logs)
    const next = await tasksApi.listRunLogs(id, after, 200)
    logs = mergeLogs(logs, next)
    if (next.length < 200 || latestLogSeq(logs) <= after) break
  }
  return logs
}

export function BatchLogPanel({ run, active, error }: {
  run?: TaskRunDetail
  active: boolean
  error: Error | null
}) {
  const { message } = App.useApp()
  const { notifyOnFinish = true } = useGamePreferences()
  const wasActive = useRef(false)
  useEffect(() => {
    if (wasActive.current && !active && notifyOnFinish) {
      if (run?.status === 'SUCCEEDED') message.success('本次执行已结束，请查看分账号结果')
      if (run?.status === 'FAILED' || run?.status === 'TIMEOUT') message.warning('本次执行存在异常，请核对日志')
    }
    wasActive.current = active
  }, [active, message, notifyOnFinish, run?.status])
  const [auto, setAuto] = useState(true)
  const [errorsOnly, setErrorsOnly] = useState(false)
  const [clearThrough, setClearThrough] = useState(0)
  const panel = useRef<HTMLDivElement>(null)
  const live = useRunLogs(active ? run?.id : undefined)
  const last = useRef<TaskLog[]>([])
  useEffect(() => {
    if (active) last.current = live.logs
  }, [live.logs, active])
  const history = useQuery({
    queryKey: ['batch-finished-logs', run?.id],
    queryFn: ({ signal }) => readFinishedLogs(run!.id!, last.current, signal),
    enabled: !!run?.id && !active,
    gcTime: 0,
  })
  const logs = active ? live.logs : history.data ?? []
  const visible = logs.filter(l => (l.seq ?? 0) > clearThrough && (!errorsOnly || l.level === 'ERROR'))
  const lastSeq = visible.at(-1)?.seq
  useEffect(() => {
    if (panel.current && auto) panel.current.scrollTop = panel.current.scrollHeight
  }, [lastSeq, auto, errorsOnly])

  const steps = run?.steps ?? []
  const done = steps.filter(s => ['SUCCEEDED', 'FAILED', 'UNKNOWN', 'CANCELED'].includes(s.status ?? '')).length
  const current = steps.find(s => s.status === 'FAILED' || s.status === 'UNKNOWN' || s.status === 'RUNNING')
  const percent = steps.length ? Math.round(done / steps.length * 100) : 0
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(visible.map(formatLine).join('\n'))
      message.success('已复制当前日志')
    } catch {
      message.error('无法访问剪贴板，请手动复制')
    }
  }

  return (
    <section className="console-card batch-section batch-log">
      <div className="batch-head">
        <h3><CodeOutlined /> 执行日志 <small>{visible.length} / 1000</small></h3>
        {run?.id && <Link to={'/tasks/runs/' + run.id}>查看详情</Link>}
      </div>
      <div className="batch-head">
        <Checkbox checked={auto} onChange={e => setAuto(e.target.checked)}>自动滚动</Checkbox>
        <Checkbox checked={errorsOnly} onChange={e => setErrorsOnly(e.target.checked)}>只看错误</Checkbox>
        <div className="batch-row">
          <Button type="text" size="small" disabled={!visible.length} icon={<CopyOutlined />} onClick={copy}>复制</Button>
          <Button type="text" size="small" disabled={!logs.length} onClick={() => setClearThrough(latestLogSeq(logs))}>清屏</Button>
        </div>
      </div>
      {run?.id && <div>
        <div className="batch-head">
          <div className="batch-row"><RunStatusTag status={run.status} />
            <small>{active ? describeRunLogMode(live.mode).label : formatDateTime(run.scheduledFor)}</small>
          </div>
          <small>已结束 {done} / {steps.length} 项</small>
        </div>
        <Progress percent={percent} size="small" status={run.status === 'FAILED' ? 'exception' : active ? 'active' : 'normal'} />
        {current && <small>{findGameTaskPreset(current.name ?? '')?.label ?? current.name}</small>}
        {run.status === 'PENDING' && <small>等待后台领取。若长时间排队，请检查任务服务是否启动。</small>}
      </div>}
      <AccountResults steps={steps} compact />
      {(error || history.error) && <Alert type="error" title={apiErrorMessage(error ?? history.error)}
        action={history.error && <Button size="small" onClick={() => void history.refetch()}>重试</Button>} />}
      <div ref={panel} className="batch-lines" role="log" aria-label="实时执行日志"
        onScroll={e => {
          const el = e.currentTarget
          if (auto && el.scrollHeight - el.scrollTop - el.clientHeight > 24) setAuto(false)
        }}>
        {!visible.length && <div className="batch-idle">
          <HistoryOutlined />
          {!run?.id ? '选择账号和功能后，执行日志会显示在这里' :
            errorsOnly ? '暂无错误日志' : active ? '等待新日志…' : history.isPending ? '读取日志中…' : '暂无日志'}
        </div>}
        {visible.map(l => <div key={l.seq} className="batch-line" data-level={l.level}>
          <time>{formatDateTime(l.createdAt).slice(-8)}</time> {l.message}
        </div>)}
      </div>
    </section>
  )
}
