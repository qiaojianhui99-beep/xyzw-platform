import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, Button, Card, Empty, Input, Select, Space, Statistic, Tabs, Tag } from 'antd'
import { ReloadOutlined, SearchOutlined, RightOutlined } from '@ant-design/icons'
import { gameTokensApi } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi } from '../../api/tasks'
import { categories, category, manualOnly } from '../../utils/batchCatalog'
import { GAME_TASK_PRESETS } from '../../utils/taskHelpers'
import { RunStatusTag } from '../../components/common/StatusTags'
import { apiErrorMessage } from '../../utils/request'

const resources: Record<string, string> = {
  level: '等级', power: '战力', levelId: '主线关卡', item1005: '招募令', item1007: '竞技场门票',
  item1008: '木材火把', item1009: '青铜火把', item1010: '咸神火把', item1011: '普通鱼竿', item1012: '黄金鱼竿',
  item2001: '木质宝箱', item2002: '青铜宝箱', item2003: '黄金宝箱', item2004: '铂金宝箱',
}

function Character({ id }: { id: string }) {
  const client = useQueryClient()
  const roles = useQuery({ queryKey: queryKeys.tokenRoles(id), queryFn: () => gameTokensApi.listRoles(id) })
  const sync = useMutation({
    mutationFn: () => tasksApi.createBatch({
      requestId: crypto.randomUUID(), targetTokenIds: [id], actions: [{ action: 'role_sync', params: {} }],
    }),
    onSuccess: () => { void client.invalidateQueries({ queryKey: ['task-runs', 'batch'] }) },
  })
  const runId = sync.data?.id
  const detail = useQuery({
    queryKey: queryKeys.taskRunDetail(runId ?? ''), enabled: !!runId,
    queryFn: () => tasksApi.getRun(runId!),
    refetchInterval: q => ['RUNNING', 'PENDING', ''].includes(q.state.data?.status ?? '') ? 2000 : false,
  })
  const status = detail.data?.status ?? sync.data?.status
  const busy = sync.isPending || status === 'RUNNING' || status === 'PENDING'
  const checkpoint = detail.data?.steps?.[0]?.checkpoint as { accounts?: {metrics?: Record<string, number>}[] } | undefined
  const metrics = Object.entries(checkpoint?.accounts?.[0]?.metrics ?? {}).filter(([key]) => key in resources)
  const error = roles.error ?? sync.error ?? detail.error
  return <div style={{ display: 'grid', gap: 14 }}>
    <Space wrap>
      {roles.data?.map(role => <Tag key={role.id}>{role.nickname || role.roleKey} · {role.server || '未知区服'}</Tag>)}
      <Button onClick={() => sync.mutate()} loading={busy} icon={<ReloadOutlined />}>读取角色与资源</Button>
      {runId && <Link to={'/tasks/runs/' + runId}><RunStatusTag status={status} /> 查看记录</Link>}
    </Space>
    {error && <Alert type="error" title={apiErrorMessage(error)} />}
    {metrics.length > 0 ?
      <div style={{ display: 'grid', gap: 10, gridTemplateColumns: 'repeat(auto-fit,minmax(112px,1fr))' }}>
        {metrics.map(([key, value]) => <div key={key} style={{ background: 'var(--color-surface-muted)', borderRadius: 8, padding: 12 }}>
          <Statistic title={resources[key]} value={value} styles={{ content: { fontSize: 18 } }} />
        </div>)}
      </div> :
      <small>{busy ? '正在读取游戏内最新状态…' : '点击读取后显示游戏返回的等级、关卡和库存。'}</small>}
  </div>
}

export function GameFeaturesPage() {
  const [params, setParams] = useSearchParams()
  const [query, setQuery] = useState('')
  const [tab, setTab] = useState('daily')
  const tokens = useQuery({ queryKey: queryKeys.tokens, queryFn: gameTokensApi.list })
  const options = (tokens.data ?? []).flatMap(t => t.id && t.status === 'ACTIVE' ? [{ value: t.id, label: t.accountName }] : [])
  const id = params.get('account') ?? options[0]?.value
  const features = GAME_TASK_PRESETS.filter(p => (tab === 'all' || category(p.kind) === tab)
    && (p.label + p.description).includes(query.trim()))
  if (tokens.error) return <Alert type="error" title={apiErrorMessage(tokens.error)} />
  if (!tokens.isPending && !options.length) return <Card><Empty description="暂无可用账号"><Link to="/tokens">前往添加账号</Link></Empty></Card>
  const valid = id && options.some(t => t.value === id)
  return <div style={{ display: 'grid', gap: 16, gridTemplateColumns: 'minmax(0, 1fr)' }}>
    <Card className="console-card" loading={tokens.isPending}>
      <div style={{ display: 'grid', gap: 16 }}>
        <Space wrap>
          <strong>当前账号</strong>
          <Select options={options} showSearch={{ optionFilterProp: 'label' }} value={valid ? id : undefined}
            onChange={account => setParams({ account }, { replace: true })}
            placeholder="选择游戏账号" aria-label="当前游戏账号" style={{ width: 'min(264px,70vw)' }} />
          {valid && <Link to={'/tasks/daily?account=' + id}>日常任务</Link>}
          {valid && <Link to={'/tasks/levels?account=' + id}>主线推关</Link>}
          <Link to="/legion-war">实时盐场</Link>
        </Space>
        {valid && <Character id={id} key={id} />}
      </div>
    </Card>
    <Card className="console-card">
      <Input placeholder="搜索游戏功能" allowClear prefix={<SearchOutlined />} style={{ maxWidth: 320 }}
        value={query} onChange={e => { setQuery(e.target.value); setTab('all') }} />
      <Tabs activeKey={tab} items={[...categories]} onChange={setTab} />
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill,minmax(min(238px,100%),1fr))', gap: 12 }}>
        {features.map(p => <Card size="small" key={p.kind} styles={{ body: { display: 'grid', height: '100%', gap: 10, gridTemplateRows: 'auto 1fr auto' } }}>
          <strong>{p.label} {manualOnly(p.kind) && <Tag>仅手动</Tag>}</strong>
          <span style={{ fontSize: 13, color: 'var(--color-text-secondary)' }}>{p.description}</span>
          {valid && <Link to={'/tasks/batch?' + new URLSearchParams({ account: id, kind: p.kind })}>配置并执行 <RightOutlined /></Link>}
        </Card>)}
      </div>
      {!features.length && <Empty description="没有匹配的功能" />}
    </Card>
  </div>
}
