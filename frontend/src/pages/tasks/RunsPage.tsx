import { HistoryOutlined, ReloadOutlined, RightOutlined } from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, Card, Empty, Grid, Select, Space, Table, Typography, type TableProps } from 'antd'
import { useMemo, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi, type TaskRun, type TaskTemplate } from '../../api/tasks'
import { RunStatusTag } from '../../components/common/StatusTags'
import { formatDateTime } from '../../utils/format'
import { apiErrorMessage } from '../../utils/request'

const { Text } = Typography
const PAGE_SIZE = 20

export function RunsPage() {
  const narrow = Grid.useBreakpoint().md === false
  const navigate = useNavigate()
  const [searchParams, setSearchParams] = useSearchParams()
  const [page, setPage] = useState(1)

  const schedulesQuery = useQuery({
    // 执行历史独立于计划生命周期：已删除计划及其模板仍需显示在筛选项与标签中。
    queryKey: queryKeys.scheduledTasksWithArchived,
    queryFn: () => tasksApi.listScheduled(true),
  })
  const templatesQuery = useQuery({
    queryKey: queryKeys.taskTemplatesWithDeleted,
    queryFn: () => tasksApi.listTemplates(true),
  })

  const schedules = useMemo(() => schedulesQuery.data ?? [], [schedulesQuery.data])
  const templates = useMemo(() => templatesQuery.data ?? [], [templatesQuery.data])
  const templateById = useMemo(() => {
    const map = new Map<string, TaskTemplate>()
    for (const t of templates) {
      if (t.id) map.set(t.id, t)
    }
    return map
  }, [templates])

  const defaultTaskId =
    schedules.find((s) => s.status !== 'ARCHIVED')?.id
    ?? schedules[0]?.id
    ?? (schedulesQuery.isPending ? '' : 'batch')
  const selectedTaskId = searchParams.get('taskId') ?? defaultTaskId
  const batch = selectedTaskId === 'batch'

  const runsQuery = useQuery({
    queryKey: queryKeys.taskRuns(selectedTaskId, page, PAGE_SIZE),
    queryFn: () =>
      batch ? tasksApi.listBatches(page, PAGE_SIZE) : tasksApi.listRuns(selectedTaskId, page, PAGE_SIZE),
    enabled: Boolean(selectedTaskId),
  })

  const records = runsQuery.data?.records ?? []
  const total = runsQuery.data?.total ?? 0

  const handleSelectTask = (taskId: string) => {
    setPage(1)
    const next = new URLSearchParams(searchParams)
    next.set('taskId', taskId)
    setSearchParams(next, { replace: true })
  }

  const columns: TableProps<TaskRun>['columns'] = [
    {
      title: 'Run ID',
      dataIndex: 'id',
      key: 'id',
      width: 200,
      render: (id: string | undefined) => (
        <Link to={`/tasks/runs/${id ?? ''}`} className="mono-num" style={{ fontSize: 13 }}>
          {(id ?? '').slice(0, 8) || '—'}
        </Link>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 120,
      render: (status: string | undefined) => <RunStatusTag status={status} />,
    },
    {
      title: batch ? '提交时间' : '计划时间',
      dataIndex: 'scheduledFor',
      key: 'scheduledFor',
      width: 185,
      render: (v: string | undefined) => (
        <span className="mono-num" style={{ color: 'var(--color-text-secondary)', fontSize: 13 }}>
          {formatDateTime(v)}
        </span>
      ),
    },
    {
      title: '开始时间',
      dataIndex: 'startedAt',
      key: 'startedAt',
      width: 185,
      render: (v: string | undefined) => (
        <span className="mono-num" style={{ color: 'var(--color-text-secondary)', fontSize: 13 }}>
          {formatDateTime(v)}
        </span>
      ),
    },
    {
      title: '结束时间',
      dataIndex: 'finishedAt',
      key: 'finishedAt',
      width: 185,
      render: (v: string | undefined) => (
        <span className="mono-num" style={{ color: 'var(--color-text-secondary)', fontSize: 13 }}>
          {formatDateTime(v)}
        </span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 120,
      fixed: narrow ? undefined : 'right',
      render: (_, record) => (
        <Button
          type="link"
          size="small"
          icon={<RightOutlined />}
          aria-label={`查看 Run ${record.id ?? ''}`}
          onClick={() => record.id && navigate(`/tasks/runs/${record.id}`)}
        >
          详情与日志
        </Button>
      ),
    },
  ]

  const selectedTask = schedules.find((s) => s.id === selectedTaskId)
  const selectedTemplate = selectedTask?.templateId
    ? templateById.get(selectedTask.templateId)
    : undefined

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
          <Space wrap>
            <HistoryOutlined style={{ color: 'var(--color-accent)' }} />
            <Text strong>执行记录</Text>
            <Select
              value={selectedTaskId || undefined}
              onChange={handleSelectTask}
              placeholder="选择定时计划筛选 Run"
              style={{ width: 'min(280px, 65vw)' }}
              options={[
                { value: 'batch', label: '批量日常 · 单次执行' },
                ...schedules.map((s) => {
                  const tpl = s.templateId ? templateById.get(s.templateId) : undefined
                  return {
                    value: s.id ?? '',
                    label: `${tpl?.name ?? '未知模板'}${s.status === 'ARCHIVED' ? '（已删除）' : ''} · ${s.cron ?? ''}`,
                  }
                }),
              ]}
            />
            {selectedTemplate && (
              <Text type="secondary" style={{ fontSize: 13 }}>
                {selectedTemplate.kind}
              </Text>
            )}
            {selectedTask?.status === 'ARCHIVED' && (
              <Text type="secondary" style={{ fontSize: 13 }}>
                该计划已删除，以下为保留的历史记录
              </Text>
            )}
          </Space>
          <Space wrap>
            <Button
              icon={<ReloadOutlined />}
              loading={runsQuery.isFetching}
              disabled={!selectedTaskId}
              onClick={() => {
                void runsQuery.refetch()
                void schedulesQuery.refetch()
              }}
            >
              刷新
            </Button>
          </Space>
        </div>
      </Card>

      {(schedulesQuery.isError || runsQuery.isError) && (
        <Alert
          type="error"
          showIcon
          title="加载执行记录失败"
          description={apiErrorMessage(runsQuery.error ?? schedulesQuery.error)}
          action={
            <Button size="small" onClick={() => void runsQuery.refetch()}>
              重试
            </Button>
          }
        />
      )}

      <Card className="console-card" styles={{ body: { padding: 0 } }}>
        <Table<TaskRun>
          rowKey={(r) => r.id ?? ''}
          columns={columns}
          dataSource={records}
          loading={schedulesQuery.isPending || runsQuery.isPending}
          scroll={{ x: 900 }}
          pagination={{
            current: page,
            pageSize: PAGE_SIZE,
            total,
            showSizeChanger: false,
            showTotal: (count) => `共 ${count} 条`,
            onChange: (nextPage) => setPage(nextPage),
          }}
          locale={{
            emptyText: batch ? (
              <Empty description="暂无批量日常记录">
                <Link to="/tasks/batch">前往批量日常</Link>
              </Empty>
            ) : (
              <Empty description="该计划暂无 Run 记录，可在定时计划页点击“触发”手动生成" />
            ),
          }}
        />
      </Card>
    </Space>
  )
}
