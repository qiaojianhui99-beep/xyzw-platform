import { ReloadOutlined, StopOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, Button, Card, Empty, Select, Space, Statistic, Tag, Typography } from 'antd'
import { useState } from 'react'
import { Link } from 'react-router'
import { gameTokensApi } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi, type TaskLog, type TaskRun } from '../../api/tasks'
import { RunStatusTag } from '../../components/common/StatusTags'
import { apiErrorMessage } from '../../utils/request'
import { useRunLogs } from '../tasks/useRunLogs'

type Point = [number, number, number, number]
interface Summary {
  date: string
  time: number
  live: boolean
  matched?: boolean
  members?: number
  opponents?: number
  winCnt?: number
  loseCnt?: number
  buildingCnt?: number
  my_winCnt?: number
  my_loseCnt?: number
  my_buildingCnt?: number
}

function readSnapshot(logs: TaskLog[]) {
  let summary: Summary | undefined
  const points: Point[] = []
  for (const line of logs) {
    const s = line.message ?? ''
    const overview = '盐场概览 '
    const position = '盐场点位 '
    try {
      if (s.includes(overview)) {
        const data = JSON.parse(s.slice(s.lastIndexOf(overview) + overview.length))
        if (typeof data?.live === 'boolean' && typeof data.date === 'string' && Number.isFinite(data.time)) {
          summary = data
        }
      } else if (s.includes(position)) {
        const rows = JSON.parse(s.slice(s.lastIndexOf(position) + position.length))
        if (Array.isArray(rows)) {
          for (const row of rows) {
            if (Array.isArray(row) && row.length === 4 && row.every(Number.isInteger)
              && row[0] >= 0 && row[0] < 41 && row[1] >= 0 && row[1] < 32) points.push(row as Point)
          }
        }
      }
    } catch {
      // 非战况消息或数据不完整时，不渲染无法核对的数据。
    }
  }
  return { summary, points }
}

function MapView({ points }: { points: Point[] }) {
  const color = (team: number) => team ? 'hsl(' + (team * 137 % 360) + ' 65% 45%)' : '#929fb1'
  const teams = Array.from(new Set(points.map(p => p[2])))
  return <>
    <svg viewBox="-8 -8 420 338" role="img" aria-label="盐场据点坐标和占领队伍"
      style={{ background: 'var(--color-surface-muted)', borderRadius: 8, width: '100%', maxHeight: 450 }}>
      {points.map(([x, y, team, type], i) =>
        <circle key={i} cx={x * 10 + (y % 2) * 5} cy={y * 10} r={type === 4 ? 5 : 4} fill={color(team)}>
          <title>{x + ',' + y + ' · ' + (team ? '队伍 ' + team : '未标注归属')}</title>
        </circle>)}
    </svg>
    <Space wrap>{teams.map(team => <Tag key={team} color={color(team)}>
      {team ? '队伍 ' + team : '未标注归属'}</Tag>)}</Space>
  </>
}

const timeFormat = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
})

export function LegionWarPage() {
  const client = useQueryClient()
  const [account, setAccount] = useState<string>()
  const [run, setRun] = useState<TaskRun>()
  const tokens = useQuery({ queryKey: queryKeys.tokens, queryFn: gameTokensApi.list })
  const options = (tokens.data ?? []).flatMap(t =>
    t.id && t.status === 'ACTIVE' ? [{ value: t.id, label: t.accountName ?? '未命名账号' }] : [])
  const selected = account ?? options[0]?.value
  const submit = useMutation({
    mutationFn: (id: string) => tasksApi.createBatch({
      requestId: crypto.randomUUID(), targetTokenIds: [id], actions: [{ action: 'legion_overview', params: {} }],
    }),
    onSuccess: created => {
      setRun(created)
      void client.invalidateQueries({ queryKey: ['task-runs', 'batch'] })
    },
  })
  const id = run?.id
  const detail = useQuery({
    queryKey: queryKeys.taskRunDetail(id ?? ''),
    enabled: !!id,
    queryFn: () => tasksApi.getRun(id!),
    refetchInterval: q => {
      const status = q.state.data?.status
      return !status || status === 'RUNNING' || status === 'PENDING' ? 2000 : false
    },
  })
  const stop = useMutation({
    mutationFn: tasksApi.cancelRun,
    onSuccess: result => {
      client.setQueryData(queryKeys.taskRunDetail(result.id!), result)
      void client.invalidateQueries({ queryKey: ['task-runs', 'batch'] })
    },
    onError: () => { void detail.refetch() },
  })
  const status = detail.data?.status ?? run?.status
  const active = status === 'PENDING' || status === 'RUNNING'
  const live = useRunLogs(active ? id : undefined)
  const completed = useQuery({
    queryKey: ['legion-overview', id],
    queryFn: () => tasksApi.listRunLogs(id!, 0, 200),
    enabled: !!id && !active,
  })
  const { summary, points } = readSnapshot(active ? live.logs : completed.data ?? [])
  const error = tokens.error ?? submit.error ?? stop.error ?? detail.error ?? completed.error
  const busy = submit.isPending || active || stop.isPending
  const columns = { display: 'grid', gridTemplateColumns: 'repeat(auto-fit,minmax(min(100%,310px),1fr))', gap: 16 }
  const stats = { display: 'grid', gridTemplateColumns: 'repeat(auto-fit,minmax(110px,1fr))', gap: 12 }

  return <div style={{ display: 'grid', gap: 16 }}>
    <Card className="console-card">
      <Space wrap size={12}>
        <Typography.Text strong>盐场战况</Typography.Text>
        <Select aria-label="选择盐场账号" loading={tokens.isLoading} disabled={busy} value={selected}
          style={{ width: 'min(240px, 65vw)' }} options={options} placeholder="选择可用账号"
          onChange={value => { setAccount(value); setRun(undefined); submit.reset(); stop.reset() }} />
        <Button type="primary" icon={<ReloadOutlined />} loading={submit.isPending}
          disabled={busy || !options.some(t => t.value === selected)}
          onClick={() => { setAccount(selected); stop.reset(); submit.mutate(selected!) }}>刷新战况</Button>
        <Button danger icon={<StopOutlined />} disabled={!active} loading={stop.isPending}
          onClick={() => id && stop.mutate(id)}>停止</Button>
        {status && <RunStatusTag status={status} />}
        {id && <Link to={'/tasks/runs/' + id}>查询详情</Link>}
      </Space>
      <Typography.Paragraph type="secondary" style={{ margin: '12px 0 0' }}>
        北京时间周六 19:55–21:00，每月第四个周日 19:55–21:30。每次刷新读取一份快照，非活动时段查询最近一场。
      </Typography.Paragraph>
    </Card>
    {error && <Alert type="error" showIcon title={apiErrorMessage(error)} />}
    {!tokens.isPending && !tokens.isError && !options.length &&
      <Alert type="info" title="暂无可查询的游戏账号" action={<Link to="/tokens">添加账号</Link>} />}
    {summary && <Space wrap>
      <Tag color={summary.live ? 'green' : 'blue'}>{summary.live ? '活动时段' : '历史战绩'}</Tag>
      <strong>{summary.date}</strong><Typography.Text type="secondary">读取于 {timeFormat.format(summary.time)}</Typography.Text>
      {summary.live && summary.matched === false && <Tag>未返回匹配信息</Tag>}
    </Space>}
    <div style={columns}>
      <Card className="console-card" title="据点地图" loading={!!id && !active && completed.isPending}>
        {points.length ? <MapView points={points} /> :
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={
            !id ? '选择账号后刷新战况' : active ? '正在读取战场信息' : summary?.live
              ? '只读接口未提供据点坐标，暂时无法显示地图。'
              : '没有可展示的据点数据，历史战绩不推算据点归属。'
          } />}
      </Card>
      <Card className="console-card" title="战况统计" loading={!!id && !active && completed.isPending}>
        {summary ? <>
          <div style={stats}>
            <Statistic title="战绩人数" value={summary.members ?? '—'} />
            {summary.live && <Statistic title="匹配队伍数" value={summary.opponents ?? '—'} />}
          </div>
          <Typography.Title level={5}>俱乐部合计</Typography.Title>
          <div style={stats}>
            <Statistic title="击杀" value={summary.winCnt ?? '—'} />
            <Statistic title="阵亡" value={summary.loseCnt ?? '—'} />
            <Statistic title="占领" value={summary.buildingCnt ?? '—'} />
          </div>
          <Typography.Title level={5}>所选账号</Typography.Title>
          <div style={stats}>
            <Statistic title="击杀" value={summary.my_winCnt ?? '—'} />
            <Statistic title="阵亡" value={summary.my_loseCnt ?? '—'} />
            <Statistic title="占领" value={summary.my_buildingCnt ?? '—'} />
          </div>
          <Typography.Paragraph type="secondary">“—” 表示尚未结算或没有相应数据。</Typography.Paragraph>
        </> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={active ? '查询中…' : '暂无战绩'} />}
      </Card>
    </div>
  </div>
}
