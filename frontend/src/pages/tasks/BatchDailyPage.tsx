import {
  CalendarOutlined, HistoryOutlined, PlayCircleFilled, ReloadOutlined,
  SearchOutlined, SettingOutlined, StopOutlined, TeamOutlined, ThunderboltOutlined,
} from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Checkbox, Empty, Input, Modal, Select, Spin, Tabs, Tag, Tooltip } from 'antd'
import { useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useSearchParams } from 'react-router'
import { gameTokensApi } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi, type BatchRunPayload, type TaskRun } from '../../api/tasks'
import { apiErrorCode, apiErrorMessage } from '../../utils/request'
import { categories, category, manualOnly } from '../../utils/batchCatalog'
import { blackMarketPurchaseInfo, checkConfig, overlappingActions, type Config } from '../../utils/batchSelection'
import { BatchTemplates } from './BatchTemplates'
import { findGameTaskPreset, GAME_TASK_PRESETS, MAX_TARGET_TOKENS, type GameTaskPreset } from '../../utils/taskHelpers'
import { BLACK_MARKET_ITEM_CATALOG, getTemplateFormSchema } from '../../utils/templateConfigForm'
import { BatchLogPanel } from './BatchLogPanel'
import { TemplateConfigFormPanel } from './TemplateConfigFormPanel'
import './batchDaily.css'

function formatPurchaseListSummary(list: readonly { itemId: number; discount: number }[]) {
  const names = new Map(BLACK_MARKET_ITEM_CATALOG.map(o => [o.value, o.label]))
  return list.map(entry => `${names.get(entry.itemId) ?? `商品 ${entry.itemId}`} ≤ ${entry.discount} 折`).join('；')
}

function confirmDetails(kind: string, config: Config) {
  return getTemplateFormSchema(kind)?.fields.flatMap(field => {
    if (field.type === 'stringArray') return []
    if (field.type === 'purchaseList') {
      const value = (config[field.key] ?? field.defaultValue) as readonly { itemId: number; discount: number }[]
      return value?.length ? [`${field.label}：${formatPurchaseListSummary(value)}`] : []
    }
    const value = config[field.key] ?? field.defaultValue
    const display = field.type === 'select'
      ? field.options.find(o => o.value === value)?.label
      : field.type === 'boolean' ? value ? '是' : '否' : String(value)
    return [field.label + ' ' + display]
  }).join(' · ')
}

function actionLabel(preset: GameTaskPreset, config: Config) {
  switch (preset.kind) {
    case 'batch_fish':
    case 'weird_use_items':
    case 'arena_battle':
    case 'genie_sweep':
    case 'batch_recruit':
      return preset.label + ' × ' + config.count
    case 'open_box':
      return preset.label + ' × ' + config.number
    case 'open_box_points':
      return preset.label + ' ≤ ' + config.maxBoxes + ' 箱'
    case 'month_fish':
    case 'month_arena':
      return preset.label + ' ≤ ' + config.limit + ' 次'
    case 'hang_up_claim':
      return config.claimReward === false ? '一键加钟' : config.fillHelpSlots === false ? '领取挂机' : preset.label
    case 'boss_tower':
      return preset.label + (config.towerRange === '1-3' ? '前 3 层' : config.towerRange === '4-5' ? '第 4、5 层' : '')
    case 'daily_routine':
      return preset.label + (config.blackMarket ? '（含黑市采购）' : '')
    default:
      return preset.label
  }
}

function editSelection<T>(list: T[], item: T) {
  return list.includes(item) ? list.filter((v) => v !== item) : [...list, item]
}

export function BatchDailyPage({ mode = 'batch' }: { mode?: 'batch' | 'levels' | 'daily' }) {
  const specialized = mode !== 'batch'
  const title = mode === 'levels' ? '主线推关' : mode === 'daily' ? '日常任务' : '批量日常任务'
  const kinds = mode === 'levels' ? ['use_torch', 'push_levels'] : ['daily_routine', 'study_quiz']
  const [query] = useSearchParams()
  const location = useLocation()
  const navigate = useNavigate()
  const restoredId = specialized && typeof location.state?.batchRunId === 'string'
    ? location.state.batchRunId as string : undefined
  const { message, modal } = App.useApp()
  const [keyword, setKeyword] = useState('')
  const [onlyChosen, setOnlyChosen] = useState(false)
  const client = useQueryClient()
  const [search, setSearch] = useState('')
  const [group, setGroup] = useState('')
  const [selected, setSelected] = useState<string[]>(() => [...new Set(query.getAll('account'))])
  const [tab, setTab] = useState('all')
  const [features, setFeatures] = useState<GameTaskPreset[]>(() =>
    specialized ? [findGameTaskPreset(mode === 'levels' ? 'push_levels' : 'daily_routine')!] :
      [...new Set(query.getAll('kind').map(findGameTaskPreset).filter((p): p is GameTaskPreset => !!p))])
  const [configs, setConfigs] = useState<Record<string, Config>>({})
  const [editor, setEditor] = useState<GameTaskPreset>()
  const [draft, setDraft] = useState<Config>({})
  const [submitted, setSubmitted] = useState<TaskRun>()
  const logRef = useRef<HTMLDivElement>(null)
  const retry = useRef<BatchRunPayload | null>(null)

  const tokens = useQuery({ queryKey: queryKeys.tokens, queryFn: gameTokensApi.list })
  const groups = useQuery({ queryKey: queryKeys.tokenGroups, queryFn: gameTokensApi.listGroups })
  const latest = useQuery({
    queryKey: queryKeys.taskRuns('batch', 1, 1),
    queryFn: () => tasksApi.listBatches(1, 1),
    enabled: !specialized,
  })
  const run: TaskRun | undefined = submitted ?? (restoredId ? { id: restoredId }
    : specialized ? undefined : latest.data?.records?.[0])
  const detail = useQuery({
    queryKey: queryKeys.taskRunDetail(run?.id ?? ''),
    queryFn: () => tasksApi.getRun(run!.id!),
    enabled: !!run?.id,
    refetchInterval: (q) => {
      if (q.state.error) return false
      const status = q.state.data?.status
      return !status || status === 'PENDING' || status === 'RUNNING' ? 2000 : false
    },
  })
  const status = detail.data?.status ?? run?.status
  const active = status === 'PENDING' || status === 'RUNNING'
  const start = useMutation({
    mutationFn: tasksApi.createBatch,
    onSuccess: (created) => {
      retry.current = null
      setSubmitted(created)
      if (specialized && created.id) {
        void navigate(location.pathname + location.search, { replace: true, state: { batchRunId: created.id } })
      }
      void client.invalidateQueries({ queryKey: ['task-runs', 'batch'] })
      if (window.matchMedia('(max-width: 960px)').matches) logRef.current?.scrollIntoView({ block: 'start' })
    },
    onError: (error) => {
      if (apiErrorCode(error) === 'BATCH_RUN_DUPLICATE') {
        retry.current = null
        setSubmitted(undefined)
        void latest.refetch()
      }
      message.error(apiErrorMessage(error))
    },
  })
  const stop = useMutation({
    mutationFn: tasksApi.cancelRun,
    onSuccess: (result) => {
      client.setQueryData(queryKeys.taskRunDetail(result.id!), result)
      void client.invalidateQueries({ queryKey: ['task-runs', 'batch'] })
      message.success('已取消本次执行')
    },
    onError: (error) => {
      message.error(apiErrorMessage(error))
      void detail.refetch()
    },
  })

  const accounts = tokens.data ?? []
  const activeIds = new Set(accounts.filter(t => t.status === 'ACTIVE').map(t => t.id))
  const targets = selected.filter(id => activeIds.has(id))
  const groupIds = groups.data?.find(g => g.id === group)?.tokenIds
  const visible = accounts.filter(t => t.id && (!group || groupIds?.includes(t.id))
    && t.accountName?.toLowerCase().includes(search.trim().toLowerCase()))
  const visibleIds = visible.flatMap(t => t.id && t.status === 'ACTIVE' ? [t.id] : [])
  const checked = visibleIds.filter(id => targets.includes(id)).length
  const hidden = targets.length - checked
  const all = checked > 0 && checked === visibleIds.length
  const changeTargets = (ids: string[]) => {
    if (ids.length > MAX_TARGET_TOKENS) return message.warning('一次最多选择 100 个账号')
    setSelected(ids)
  }
  const openEditor = (preset: GameTaskPreset) => {
    setEditor(preset)
    setDraft(configs[preset.kind] ?? preset.config)
  }
  const schema = editor && getTemplateFormSchema(editor.kind)
  const catalog = categories.slice(1).flatMap(group => GAME_TASK_PRESETS.filter(p => category(p.kind) === group.key))
  const available = (onlyChosen ? features : catalog).filter(p =>
    (tab === 'all' || category(p.kind) === tab) &&
    (p.label + p.kind + p.description).toLowerCase().includes(keyword.toLowerCase().trim()))
  const overlaps = overlappingActions({ features, configs })
  const execute = () => {
    const ordered = specialized ? kinds.flatMap(kind => features.filter(f => f.kind === kind)) : features
    const actions = ordered.map(p => ({ action: p.kind, params: configs[p.kind] ?? p.config }))
    for (const [index, item] of actions.entries()) {
      const error = checkConfig(item.action, item.params)
      if (error) {
        openEditor(ordered[index])
        message.warning(error)
        return
      }
    }
    const blackMarketInfo = blackMarketPurchaseInfo(actions)
    if (specialized || actions.some(a => manualOnly(a.action)) || overlaps.length || hidden > 0 || blackMarketInfo) {
      modal.confirm({
        title: '确认本次执行',
        width: 560,
        okText: '确认执行',
        cancelText: '返回检查',
        content: <div style={{ maxHeight: '54vh', overflowY: 'auto', overflowWrap: 'anywhere' }}>
          {hidden > 0 && <Alert type="warning" title={'包含筛选外的 ' + hidden + ' 个账号'} />}
          <p>共 {targets.length} 个账号，每个账号都将执行以下操作。</p>
          <div style={{ maxHeight: 104, overflowY: 'auto', display: 'flex', flexWrap: 'wrap', gap: 6 }}>
            {targets.map(id => <Tag key={id}>{accounts.find(t => t.id === id)?.accountName || id.slice(0, 8)}</Tag>)}
          </div>
          <p>{targets.map(id => accounts.find(t => t.id === id)?.accountName).join('、')}</p>
          {overlaps.length > 0 && <Alert type="warning" title={'以下操作可能重复执行：' + overlaps.join('、')} />}
          {blackMarketInfo && <Alert type="warning" style={{ marginBlock: 8 }}
            title={'本次包含黑市采购消耗（' + blackMarketInfo.sources.join('、') + '）'}
            description={blackMarketInfo.syncedPurchaseList?.length
              ? `本次将先同步采购清单（${formatPurchaseListSummary(blackMarketInfo.syncedPurchaseList)}），再对 ${targets.length} 个账号分别按游戏内黑市规则扣费采购，请核对金砖/金币余额与折扣阈值。`
              : `本次未包含“黑市采购清单同步”，将直接按 ${targets.length} 个账号当前游戏内已保存的黑市采购清单执行扣费采购；如需修改清单请先执行“黑市采购清单同步”。`} />}
          {ordered.map((p, i) => {
            const params = actions[i].params
            return <div key={p.kind} style={{ marginBlock: 12 }}>
              <strong>{i + 1}. {actionLabel(p, params)}</strong>
              {manualOnly(p.kind) && <div>{p.description}</div>}
              <div>{confirmDetails(p.kind, params)}</div>
              {typeof params.maxUnitPrice === 'number' && typeof params.count === 'number'
                ? <b>全部账号预计最多消耗 {params.maxUnitPrice * params.count * targets.length} 盐锭</b> : null}
            </div>
          })}
        </div>,
        onOk: () => submit(actions.map(a => manualOnly(a.action)
          ? { ...a, params: { ...a.params, confirmed: true } } : a)),
      })
    } else submit(actions)
  }
  const submit = (actions: BatchRunPayload['actions']) => {
    // 网络中断时，同一份选择重试沿用请求编号，避免创建两次。
    const previous = retry.current
    const same = previous && JSON.stringify([previous.targetTokenIds, previous.actions]) === JSON.stringify([targets, actions])
    const payload = same ? previous : { requestId: crypto.randomUUID(), targetTokenIds: targets, actions }
    retry.current = payload
    start.mutate(payload)
  }
  const locked = active || start.isPending || (!!run?.id && detail.isPending)
  const buttons = (
    <div className="batch-row batch-buttons">
      <Button type="primary" icon={<PlayCircleFilled />} onClick={execute} loading={start.isPending}
        disabled={locked || !features.length || !targets.length || targets.length > MAX_TARGET_TOKENS || tokens.isError || (!specialized && (latest.isPending || latest.isError))}>
        开始执行
      </Button>
      <Button danger icon={<StopOutlined />} disabled={!active || !run?.id}
        loading={stop.isPending} onClick={() => run?.id && stop.mutate(run.id)}>停止</Button>
    </div>
  )

  return (
    <div className="batch-page">
      <section className="console-card batch-section batch-toolbar">
        <div className="batch-head">
          <h2>{title}</h2>
          <div className="batch-row">
            <Link to="/tasks/schedules"><CalendarOutlined /> 定时计划</Link>
            <Link aria-label="执行记录" to="/tasks/runs?taskId=batch"><HistoryOutlined /> 执行记录</Link>
          </div>
        </div>
        <div className="batch-head batch-bar">
          {buttons}
          {active && !submitted ? <span>正在查看最近一次执行</span> : <span>已选 <b>{targets.length}</b> 个账号 · <b>{features.length}</b> 项功能　仅执行一次</span>}
        </div>
        {features.length > 0 && <div className="batch-order">执行顺序
          {(specialized ? kinds.flatMap(k => features.filter(f => f.kind === k)) : features).map((p, i) => (
            <Tag key={p.kind} color="blue">{i + 1} · {actionLabel(p, configs[p.kind] ?? p.config)}</Tag>
          ))}
        </div>}
        {!specialized && latest.isError && <Alert type="error" title="无法读取批量记录" description={apiErrorMessage(latest.error)}
          action={<Button onClick={() => void latest.refetch()}>重试</Button>} />}
      </section>
      <div className="batch-main">
        <section className="console-card batch-section">
          <div className="batch-head">
            <h3><TeamOutlined /> 账号列表 <small>{targets.length} / {activeIds.size}</small></h3>
            <div className="batch-row">
              <Link to="/tokens">管理账号</Link>
              <Button size="small" type="text" aria-label="刷新账号" icon={<ReloadOutlined spin={tokens.isFetching} />}
                onClick={() => { void tokens.refetch(); void groups.refetch() }} />
            </div>
          </div>
          <div className="batch-filter">
            <Input allowClear prefix={<SearchOutlined />} placeholder="搜索账号" value={search}
              onChange={e => setSearch(e.target.value)} />
            <Select aria-label="筛选分组" value={group} onChange={setGroup}
              options={[{ value: '', label: '全部分组' }, ...(groups.data ?? []).map(g => ({ value: g.id, label: g.name }))]} />
          </div>
          {groups.isError && <Alert type="warning" title="分组读取失败，可刷新账号重试" />}
          {tokens.isError ? <Alert type="error" title={apiErrorMessage(tokens.error)} /> :
            tokens.isPending ? <Spin /> : !accounts.length ?
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无游戏账号"><Link to="/tokens?action=wechat-qr">微信扫码添加账号</Link></Empty> :
              <>
                <div className="batch-head">
                  <Checkbox checked={all} indeterminate={checked > 0 && !all} disabled={locked || !visibleIds.length}
                    onChange={() => changeTargets(all ? targets.filter(id => !visibleIds.includes(id))
                      : [...new Set([...targets, ...visibleIds])])}>全选当前列表（{visibleIds.length}）</Checkbox>
                  <Button type="link" size="small" disabled={locked || !targets.length} onClick={() => setSelected([])}>清空账号</Button>
                </div>
                {hidden > 0 && <small>当前筛选外还有 {hidden} 个已选账号，会一同执行。</small>}
                <div className="batch-grid batch-accounts">
                  {visible.map(t => <Checkbox key={t.id} className="batch-account" disabled={locked || t.status !== 'ACTIVE'}
                    checked={targets.includes(t.id!)} onChange={() => changeTargets(editSelection(targets, t.id!))}>
                    {t.accountName} {t.status !== 'ACTIVE' && <small>不可用</small>}
                  </Checkbox>)}
                  {!visible.length && <small>没有匹配的账号</small>}
                </div>
              </>}
        </section>

        {specialized ? <section className="console-card batch-section">
          <div className="batch-head">
            <h3><ThunderboltOutlined /> {mode === 'levels' ? '推关设置' : '今日任务'}</h3>
            <Link to={'/tasks/batch?' + new URLSearchParams(targets.map(id => ['account', id]))}>更多功能</Link>
          </div>
          <small>{mode === 'levels' ? '火把只在勾选时使用一次。随后按关数和失败重试上限自动推进，可随时停止。' :
            '每个账号按自己的游戏进度补齐日常。答题独立勾选，执行前请核对资源消耗。'}</small>
          {kinds.map(kind => {
            const p = findGameTaskPreset(kind)!
            const checked = features.includes(p)
            const config = configs[kind] ?? p.config
            return <div key={kind} style={{ display: 'grid', gap: 10 }}>
              <Checkbox checked={checked} disabled={locked}
                onChange={() => setFeatures(editSelection(features, p))}><strong>{p.label}</strong></Checkbox>
              {checked && <fieldset disabled={locked} inert={locked} style={{ minWidth: 0, padding: 0, border: 0 }}>
                <TemplateConfigFormPanel schema={getTemplateFormSchema(kind)!} config={config}
                  onChangeField={(key, value) => setConfigs(prev => ({
                    ...prev, [kind]: { ...(prev[kind] ?? p.config), [key]: value },
                  }))} />
              </fieldset>}
            </div>
          })}
        </section> : <section className="console-card batch-section">
          <div className="batch-head">
            <h3><ThunderboltOutlined /> 批量功能列表</h3>
            <Button type="link" size="small" disabled={locked || !features.length} onClick={() => { setFeatures([]); setOnlyChosen(false) }}>清空功能</Button>
          </div>
          <div className="batch-head">
            <div className="batch-row">
              <BatchTemplates selection={{ features, configs }} locked={locked} load={next => {
                setFeatures(next.features)
                setConfigs(next.configs)
                setOnlyChosen(true)
                setKeyword('')
                setTab('all')
              }} />
            </div>
            <Checkbox checked={onlyChosen} onChange={e => {
              setOnlyChosen(e.target.checked)
              setTab('all')
              setKeyword('')
            }}>仅看已选</Checkbox>
          </div>
          <Input allowClear prefix={<SearchOutlined />} placeholder="搜索功能" value={keyword}
            onChange={e => { setKeyword(e.target.value); setTab('all') }} />
          <Tabs size="small" items={[...categories]} activeKey={tab} onChange={setTab} />
          <small>按勾选顺序执行。点齿轮调整参数，开箱、招募等操作会消耗游戏资源。</small>
          {overlaps.length > 0 && <Alert type="warning" title={'部分功能重叠，请核对：' + overlaps.join('、')} />}
          {!available.length && <small>{onlyChosen ? '没有符合条件的已选功能' : '没有匹配的功能'}</small>}
          <div className="batch-grid">
            {available.map(p => {
              const picked = features.includes(p)
              const configurable = !!getTemplateFormSchema(p.kind)?.fields.length
              return <div key={p.kind} className={'batch-feature' + (picked ? ' picked' : '')}>
                <Tooltip title={p.description + (manualOnly(p.kind) ? ' 仅限手动执行。' : '')} mouseEnterDelay={0.6}>
                  <Checkbox checked={picked} disabled={locked} onChange={() => setFeatures(editSelection(features, p))}>{p.label}</Checkbox>
                </Tooltip>
                {configurable && <Button size="small" type="text" disabled={locked} aria-label={'设置' + p.label}
                  icon={<SettingOutlined />} onClick={() => openEditor(p)} />}
              </div>
            })}
          </div>
        </section>}
      </div>
      <div className="batch-side" ref={logRef}>
        <BatchLogPanel key={run?.id} run={detail.data ?? run} active={active} error={detail.error} />
      </div>
      <Modal open={!!editor} destroyOnHidden title={schema?.title} onCancel={() => setEditor(undefined)}
        width={680} okText="保存设置" onOk={() => {
          if (!editor) return
          const error = checkConfig(editor.kind, draft)
          if (error) return message.warning(error)
          setConfigs({ ...configs, [editor.kind]: draft })
          setEditor(undefined)
        }}>
        {editor && <p>{editor.description}{manualOnly(editor.kind) && ' 仅限手动执行。'}</p>}
        {schema && <TemplateConfigFormPanel schema={schema} config={draft}
          onChangeField={(key, value) => setDraft(prev => ({ ...prev, [key]: value }))} />}
      </Modal>
    </div>
  )
}
