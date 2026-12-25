import {
  ArrowDownOutlined,
  ArrowLeftOutlined,
  ClearOutlined,
  ReloadOutlined,
  SearchOutlined,
  StopOutlined,
  WifiOutlined,
} from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  AutoComplete,
  Button,
  Card,
  Checkbox,
  Descriptions,
  Empty,
  Input,
  Popconfirm,
  Space,
  Spin,
  Tag,
  Typography,
} from 'antd'
import { useEffect, useMemo, useRef, useState } from 'react'
import { useNavigate, useParams } from 'react-router'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi, type TaskLog, type TaskRunStep } from '../../api/tasks'
import { RunStatusTag } from '../../components/common/StatusTags'
import { formatDateTime } from '../../utils/format'
import {
  ALL_LOG_LEVELS,
  DEFAULT_RUN_LOG_FILTER,
  extractLogAccountNames,
  filterRunLogs,
  hasActiveLogFilter,
  type LogLevelCategory,
  type RunLogFilter,
} from '../../utils/logFilter'
import { apiErrorCode, apiErrorMessage } from '../../utils/request'
import { findGameTaskPreset, shouldPollRunDetail } from '../../utils/taskHelpers'
import { AccountResults } from './AccountResults'
import { describeRunLogMode, useRunLogs } from './useRunLogs'

const { Text } = Typography

function logLevelColor(level?: string): string {
  switch ((level ?? '').toUpperCase()) {
    case 'ERROR':
    case 'FATAL':
      return 'error'
    case 'WARN':
    case 'WARNING':
      return 'warning'
    case 'DEBUG':
    case 'TRACE':
      return 'default'
    case 'INFO':
      return 'processing'
    default:
      return 'default'
  }
}

function LogLine({ log }: { log: TaskLog }) {
  return (
    <div
      style={{
        display: 'flex',
        gap: 10,
        padding: '3px 0',
        borderBottom: '1px solid var(--color-border)',
        alignItems: 'flex-start',
      }}
    >
      <span className="mono-num" style={{ color: 'var(--color-text-muted)', flexShrink: 0 }}>
        {String(log.seq ?? '').padStart(4, '0')}
      </span>
      <span className="mono-num" style={{ color: 'var(--color-text-muted)', flexShrink: 0 }}>
        {formatDateTime(log.createdAt)}
      </span>
      <Tag
        color={logLevelColor(log.level)}
        style={{ marginInlineEnd: 0, flexShrink: 0, minWidth: 52, textAlign: 'center' }}
      >
        {(log.level ?? 'LOG').toUpperCase()}
      </Tag>
      <span style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word', flex: 1 }}>
        {log.message ?? ''}
      </span>
    </div>
  )
}

function LogPanel({ runId }: { runId: string }) {
  const { logs, mode } = useRunLogs(runId)
  const [filter, setFilter] = useState<RunLogFilter>(DEFAULT_RUN_LOG_FILTER)
  const [autoScroll, setAutoScroll] = useState(true)
  const containerRef = useRef<HTMLDivElement | null>(null)

  const accountNames = useMemo(() => extractLogAccountNames(logs), [logs])
  const filteredLogs = useMemo(() => filterRunLogs(logs, filter), [logs, filter])
  const activeFilter = useMemo(() => hasActiveLogFilter(filter), [filter])
  const modeDisplay = describeRunLogMode(mode)

  useEffect(() => {
    const el = containerRef.current
    if (autoScroll && el) {
      el.scrollTop = el.scrollHeight
    }
  }, [filteredLogs, autoScroll])

  const handleScroll = () => {
    const el = containerRef.current
    if (!el) return
    const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight
    setAutoScroll(distanceToBottom < 24)
  }

  const resumeAutoScroll = () => {
    setAutoScroll(true)
    const el = containerRef.current
    if (el) el.scrollTop = el.scrollHeight
  }

  const clearFilters = () => {
    setFilter(DEFAULT_RUN_LOG_FILTER)
  }

  return (
    <Card
      className="console-card"
      title="运行日志"
      extra={
        <Space size={8} wrap>
          <Text type="secondary" style={{ fontSize: 12 }} data-testid="run-log-count">
            显示 {filteredLogs.length} / 共 {logs.length} 条（内存上限 1000）
          </Text>
          <Tag
            data-testid="run-log-mode-tag"
            icon={modeDisplay.spinning ? <ReloadOutlined spin /> : <WifiOutlined />}
            color={modeDisplay.color}
          >
            {modeDisplay.label}
          </Tag>
          {!autoScroll && (
            <Button size="small" icon={<ArrowDownOutlined />} onClick={resumeAutoScroll}>
              恢复自动滚动
            </Button>
          )}
        </Space>
      }
    >
      <div
        data-testid="run-log-filters"
        style={{
          display: 'flex',
          flexWrap: 'wrap',
          alignItems: 'center',
          gap: 10,
          marginBottom: 12,
          padding: '8px 10px',
          borderRadius: 8,
          border: '1px solid var(--color-border)',
          background: 'var(--color-surface-muted)',
        }}
      >
        <Space size={6} align="center">
          <Text type="secondary" style={{ fontSize: 12 }}>
            级别：
          </Text>
          <Checkbox.Group<LogLevelCategory>
            value={[...filter.levels]}
            options={ALL_LOG_LEVELS.map((lvl) => ({ label: lvl, value: lvl }))}
            onChange={(values) =>
              setFilter((prev) => ({ ...prev, levels: values as LogLevelCategory[] }))
            }
          />
        </Space>

        <Input
          size="small"
          allowClear
          aria-label="按关键词筛选日志"
          placeholder="搜索日志关键词"
          prefix={<SearchOutlined style={{ color: 'var(--color-text-muted)' }} />}
          value={filter.keyword}
          onChange={(e) => setFilter((prev) => ({ ...prev, keyword: e.target.value }))}
          style={{ width: 200 }}
        />

        <AutoComplete
          size="small"
          allowClear
          aria-label="按账号筛选日志"
          placeholder="按账号筛选（如 [主力号]）"
          value={filter.account}
          options={accountNames.map((name) => ({ value: name, label: name }))}
          onChange={(value) => setFilter((prev) => ({ ...prev, account: value ?? '' }))}
          style={{ width: 210 }}
        />

        <Button
          size="small"
          icon={<ClearOutlined />}
          disabled={!activeFilter}
          onClick={clearFilters}
        >
          清空筛选
        </Button>
      </div>

      {!autoScroll && (
        <Alert
          type="info"
          showIcon
          title="已暂停自动滚动（向上查看历史日志中）"
          style={{ marginBottom: 12 }}
          action={
            <Button size="small" onClick={resumeAutoScroll}>
              回到底部
            </Button>
          }
        />
      )}

      <div
        ref={containerRef}
        onScroll={handleScroll}
        data-testid="run-log-panel"
        style={{
          height: 360,
          overflowY: 'auto',
          padding: '10px 12px',
          borderRadius: 8,
          border: '1px solid var(--color-border)',
          background: 'var(--color-surface-muted)',
          fontFamily: 'var(--font-mono)',
          fontSize: 12,
          lineHeight: 1.7,
          color: 'var(--color-text-primary)',
        }}
      >
        {logs.length === 0 ? (
          <Text type="secondary">暂无日志（Worker 产生日志后将自动增量显示）</Text>
        ) : filteredLogs.length === 0 ? (
          <div style={{ padding: '48px 0', textAlign: 'center' }}>
            <Empty
              image={Empty.PRESENTED_IMAGE_SIMPLE}
              description="当前筛选条件下无匹配日志"
            >
              <Button size="small" onClick={clearFilters}>
                清空筛选
              </Button>
            </Empty>
          </div>
        ) : (
          filteredLogs.map((log) => (
            <LogLine key={`${log.seq ?? log.id ?? log.createdAt}`} log={log} />
          ))
        )}
      </div>
    </Card>
  )
}

function StepItem({ step }: { step: TaskRunStep }) {
  const checkpoint =
    step.checkpoint === null || step.checkpoint === undefined
      ? null
      : JSON.stringify(step.checkpoint, null, 2)
  return (
    <Space orientation="vertical" size={6} style={{ width: '100%' }}>
      <Space wrap size={10}>
        <Tag className="mono-num" style={{ marginInlineEnd: 0 }}>
          步骤 {step.stepNo ?? '-'}
        </Tag>
        <Text strong>{findGameTaskPreset(step.name ?? '')?.label || step.name || '未命名步骤'}</Text>
        <RunStatusTag status={step.status} />
        <Text type="secondary" className="mono-num" style={{ fontSize: 12 }}>
          {formatDateTime(step.updatedAt)}
        </Text>
      </Space>
      {Array.isArray((step.checkpoint as { accounts?: unknown } | undefined)?.accounts) ? (
        <AccountResults steps={[step]} />
      ) : (
        checkpoint && (
          <pre
            className="mono-num"
            style={{
              margin: 0,
              padding: '8px 10px',
              borderRadius: 6,
              background: 'var(--color-surface-muted)',
              border: '1px solid var(--color-border)',
              fontSize: 12,
              whiteSpace: 'pre-wrap',
              wordBreak: 'break-word',
              color: 'var(--color-text-secondary)',
            }}
          >
            {checkpoint}
          </pre>
        )
      )}
    </Space>
  )
}

function RunDetailContent({ runId }: { runId: string }) {
  const { message } = App.useApp()
  const navigate = useNavigate()
  const queryClient = useQueryClient()

  const detailQuery = useQuery({
    queryKey: queryKeys.taskRunDetail(runId),
    queryFn: () => tasksApi.getRun(runId),
    refetchInterval: (query) => (shouldPollRunDetail(query.state.data) ? 2000 : false),
  })

  const cancelMutation = useMutation({
    mutationFn: () => tasksApi.cancelRun(runId),
    onSuccess: async (updated) => {
      queryClient.setQueryData(queryKeys.taskRunDetail(runId), updated)
      await queryClient.invalidateQueries({ queryKey: ['task-runs'] })
      message.success('Run 已取消')
    },
    onError: async (error) => {
      // 取消确认期间 Run 恰好自然结束属于正常竞态：刷新到最新终态，不展示技术性错误码文案。
      if (apiErrorCode(error) === 'RUN_STATE_TRANSITION_INVALID') {
        await detailQuery.refetch()
        await queryClient.invalidateQueries({ queryKey: ['task-runs'] })
        message.info('Run 状态已变化，已刷新为最新详情')
        return
      }
      message.error(apiErrorMessage(error, '取消 Run 失败'))
    },
  })

  const run = detailQuery.data
  const status = run?.status
  const canCancel = status === 'PENDING' || status === 'RUNNING'
  const steps = run?.steps ?? []

  return (
    <Space orientation="vertical" size={16} style={{ width: '100%' }}>
      <Card className="console-card" styles={{ body: { padding: '16px 20px' } }}>
        <div
          style={{
            display: 'flex',
            flexWrap: 'wrap',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 12,
          }}
        >
          <Space wrap size={12}>
            <Button
              type="text"
              icon={<ArrowLeftOutlined />}
              onClick={() => navigate(run && !run.taskId ? '/tasks/runs?taskId=batch' : '/tasks/runs')}
              aria-label="返回执行记录列表"
            >
              返回列表
            </Button>
            <Text strong style={{ fontSize: 15 }}>
              Run 详情
            </Text>
            <Text className="mono-num" style={{ color: 'var(--color-text-secondary)', fontSize: 13 }}>
              {runId}
            </Text>
            {status && <RunStatusTag status={status} />}
          </Space>
          <Space wrap>
            <Button
              icon={<ReloadOutlined />}
              loading={detailQuery.isFetching}
              onClick={() => void detailQuery.refetch()}
            >
              刷新
            </Button>
            <Popconfirm
              title="确认取消该 Run？"
              description="仅 PENDING / RUNNING 状态可取消，取消后不可恢复。"
              okText="确认取消"
              cancelText="再想想"
              disabled={!canCancel}
              onConfirm={() => cancelMutation.mutate()}
            >
              <Button
                danger
                icon={<StopOutlined />}
                disabled={!canCancel}
                loading={cancelMutation.isPending}
              >
                取消 Run
              </Button>
            </Popconfirm>
          </Space>
        </div>
      </Card>

      {detailQuery.isError && (
        <Alert
          type="error"
          showIcon
          title="加载 Run 详情失败"
          description={apiErrorMessage(detailQuery.error)}
          action={
            <Button size="small" onClick={() => void detailQuery.refetch()}>
              重试
            </Button>
          }
        />
      )}

      {detailQuery.isPending ? (
        <Card className="console-card">
          <div style={{ display: 'grid', placeItems: 'center', minHeight: 160 }}>
            <Spin description="加载 Run 详情中…" />
          </div>
        </Card>
      ) : run ? (
        <>
          <Card className="console-card" title="基础信息">
            <Descriptions column={{ xs: 1, sm: 2, lg: 3 }} size="small" colon={false}>
              <Descriptions.Item label="Run ID">
                <Text className="mono-num">{run.id}</Text>
              </Descriptions.Item>
              <Descriptions.Item label={run.taskId ? '计划任务 ID' : '任务来源'}>
                <Text className="mono-num">{run.taskId ?? '批量日常 · 单次执行'}</Text>
              </Descriptions.Item>
              <Descriptions.Item label={run.taskId ? '计划时间' : '提交时间'}>
                <Text className="mono-num">{formatDateTime(run.scheduledFor)}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="开始时间">
                <Text className="mono-num">{formatDateTime(run.startedAt)}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="结束时间">
                <Text className="mono-num">{formatDateTime(run.finishedAt)}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="Worker ID">
                <Text className="mono-num">{run.workerId || '—'}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="租约持有者">
                <Text className="mono-num">{run.leaseOwner || '—'}</Text>
              </Descriptions.Item>
              <Descriptions.Item label="租约到期">
                <Text className="mono-num">{formatDateTime(run.leaseUntil)}</Text>
              </Descriptions.Item>
            </Descriptions>
          </Card>

          <Card
            className="console-card"
            title={`执行步骤（${steps.length}）`}
            styles={{ body: { padding: steps.length ? '0 20px' : undefined } }}
          >
            {steps.length === 0 ? (
              <Empty description="暂无步骤记录（Worker 领取执行后写入）" />
            ) : (
              <div>
                {steps.map((step, index) => (
                  <div
                    key={step.id ?? String(step.stepNo ?? index)}
                    style={{
                      padding: '14px 0',
                      borderBottom:
                        index < steps.length - 1 ? '1px solid var(--color-border)' : 'none',
                    }}
                  >
                    <StepItem step={step} />
                  </div>
                ))}
              </div>
            )}
          </Card>

          <LogPanel runId={runId} />
        </>
      ) : null}
    </Space>
  )
}

export function RunDetailPage() {
  const { runId } = useParams<{ runId: string }>()
  if (!runId) {
    return (
      <Card className="console-card">
        <Empty description="缺少 Run ID" />
      </Card>
    )
  }
  return <RunDetailContent key={runId} runId={runId} />
}
