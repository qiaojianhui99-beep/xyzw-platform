import {
  DeleteOutlined,
  EditOutlined,
  PauseCircleOutlined,
  PlayCircleOutlined,
  PlusOutlined,
  ReloadOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Card,
  Empty,
  Form,
  Grid,
  Input,
  Modal,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  type TableProps,
} from 'antd'
import { useMemo, useState } from 'react'
import { useNavigate } from 'react-router'
import { gameTokensApi, type TokenGroup, type TokenSummary } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi, type ScheduledTask, type TaskTemplate } from '../../api/tasks'
import { ScheduleStatusTag } from '../../components/common/StatusTags'
import { formatDateTime } from '../../utils/format'
import { apiErrorCode, apiErrorMessage } from '../../utils/request'
import {
  MAX_TARGET_TOKENS,
  mergeGroupTargets,
  removeTargets,
  validateCronExpr,
} from '../../utils/taskHelpers'

const { Text } = Typography

/** 将 Cron 的 nextRunTimes 以明确时区展示，避免浏览器本地时区误读服务端配置时区。 */
function formatScheduledTime(iso: string | undefined, timeZone: string | undefined): string {
  if (!iso) return '—'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  try {
    return new Intl.DateTimeFormat('zh-CN', {
      timeZone: timeZone || undefined,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hour12: false,
    }).format(date)
  } catch {
    return `${iso} (${timeZone ?? '未知时区'})`
  }
}

interface ScheduleFormValues {
  templateId: string
  cron: string
  targetTokenIds: string[]
}

export function SchedulesPage() {
  const narrow = Grid.useBreakpoint().md === false
  const { message } = App.useApp()
  const navigate = useNavigate()
  const queryClient = useQueryClient()

  const [editorOpen, setEditorOpen] = useState(false)
  const [editing, setEditing] = useState<ScheduledTask | null>(null)
  const [form] = Form.useForm<ScheduleFormValues>()

  const templatesQuery = useQuery({
    queryKey: queryKeys.taskTemplates,
    queryFn: () => tasksApi.listTemplates(),
  })
  const schedulesQuery = useQuery({
    queryKey: queryKeys.scheduledTasks,
    queryFn: () => tasksApi.listScheduled(),
  })
  const tokensQuery = useQuery({
    queryKey: queryKeys.tokens,
    queryFn: gameTokensApi.list,
  })
  const groupsQuery = useQuery({
    queryKey: queryKeys.tokenGroups,
    queryFn: gameTokensApi.listGroups,
  })

  const templates = useMemo(() => templatesQuery.data ?? [], [templatesQuery.data])
  const schedules = useMemo(() => schedulesQuery.data ?? [], [schedulesQuery.data])
  const tokens = useMemo(() => tokensQuery.data ?? [], [tokensQuery.data])
  const groups = useMemo(() => groupsQuery.data ?? [], [groupsQuery.data])

  const activeTokenIds = useMemo(
    () => new Set(tokens.filter((t) => t.status === 'ACTIVE').map((t) => t.id ?? '')),
    [tokens],
  )
  const tokenNameById = useMemo(() => {
    const map = new Map<string, string>()
    for (const token of tokens) {
      if (token.id) map.set(token.id, token.accountName ?? token.maskedHint ?? token.id)
    }
    return map
  }, [tokens])
  const templateById = useMemo(() => {
    const map = new Map<string, TaskTemplate>()
    for (const template of templates) {
      if (template.id) map.set(template.id, template)
    }
    return map
  }, [templates])

  const refreshSchedules = () =>
    queryClient.invalidateQueries({ queryKey: queryKeys.scheduledTasks })

  const saveMutation = useMutation({
    mutationFn: async ({
      id,
      templateId,
      cron,
      targetTokenIds,
    }: {
      id?: string
      templateId: string
      cron: string
      targetTokenIds: string[]
    }) => {
      const payload = { templateId, cron: cron.trim(), targetTokenIds }
      return id ? tasksApi.updateScheduled(id, payload) : tasksApi.createScheduled(payload)
    },
    onSuccess: async () => {
      await refreshSchedules()
      message.success(editing ? '定时计划已更新' : '定时计划已创建')
      setEditorOpen(false)
      setEditing(null)
    },
    onError: (error) => message.error(apiErrorMessage(error, '保存定时计划失败')),
  })

  const pauseMutation = useMutation({
    mutationFn: (id: string) => tasksApi.pauseScheduled(id),
    onSuccess: async () => {
      await refreshSchedules()
      message.success('定时计划已暂停')
    },
    onError: (error) => message.error(apiErrorMessage(error, '暂停定时计划失败')),
  })

  const resumeMutation = useMutation({
    mutationFn: (id: string) => tasksApi.resumeScheduled(id),
    onSuccess: async () => {
      await refreshSchedules()
      message.success('定时计划已恢复启用')
    },
    onError: (error) => message.error(apiErrorMessage(error, '恢复定时计划失败')),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => tasksApi.deleteScheduled(id),
    onSuccess: async () => {
      await refreshSchedules()
      message.success('定时计划已删除')
    },
    onError: (error) => message.error(apiErrorMessage(error, '删除定时计划失败')),
  })

  const triggerMutation = useMutation({
    mutationFn: (taskId: string) => tasksApi.createRun(taskId, new Date().toISOString()),
    onSuccess: async (run) => {
      await queryClient.invalidateQueries({ queryKey: ['task-runs'] })
      message.success('已生成 Run 记录')
      if (run.id) navigate(`/tasks/runs/${run.id}`)
    },
    onError: (error) => {
      if (apiErrorCode(error) === 'TASK_RUN_DUPLICATE') {
        message.warning('该计划时间已生成过 Run，请稍后再试')
        return
      }
      message.error(apiErrorMessage(error, '手动触发 Run 失败'))
    },
  })

  const openEditor = (task?: ScheduledTask) => {
    setEditing(task ?? null)
    form.setFieldsValue({
      templateId: task?.templateId ?? '',
      cron: task?.cron ?? '0 0 12 * * *',
      targetTokenIds: task?.targetTokenIds ?? [],
    })
    setEditorOpen(true)
  }

  const closeEditor = () => {
    setEditorOpen(false)
    setEditing(null)
  }

  const handleSubmit = async () => {
    const values = await form.validateFields()
    saveMutation.mutate({
      id: editing?.id,
      templateId: values.templateId,
      cron: values.cron,
      targetTokenIds: values.targetTokenIds,
    })
  }

  const toggleGroupTargets = (group: TokenGroup) => {
    const current = form.getFieldValue('targetTokenIds') ?? []
    const groupActiveIds = (group.tokenIds ?? []).filter((id) => activeTokenIds.has(id))
    const allSelected =
      groupActiveIds.length > 0 && groupActiveIds.every((id) => current.includes(id))
    const next = allSelected
      ? removeTargets(current, groupActiveIds)
      : mergeGroupTargets(current, groupActiveIds, activeTokenIds).slice(0, MAX_TARGET_TOKENS)
    form.setFieldValue('targetTokenIds', next)
  }

  const columns: TableProps<ScheduledTask>['columns'] = [
    {
      title: '引用模板',
      dataIndex: 'templateId',
      key: 'templateId',
      render: (templateId: string | undefined) => {
        const template = templateId ? templateById.get(templateId) : undefined
        if (!template) {
          return (
            <Text type="secondary" className="mono-num" style={{ fontSize: 12 }}>
              {templateId || '未知模板'}
            </Text>
          )
        }
        return (
          <Space orientation="vertical" size={2}>
            <Text strong>{template.name}</Text>
            <Tag color="blue" style={{ marginInlineEnd: 0 }}>
              {template.kind}
            </Tag>
          </Space>
        )
      },
    },
    {
      title: 'Cron / 时区',
      dataIndex: 'cron',
      key: 'cron',
      width: 250,
      render: (cron: string | undefined, record) => (
        <Space orientation="vertical" size={2}>
          <Text code className="mono-num">
            {cron || '—'}
          </Text>
          <Tag color="geekblue" style={{ marginInlineEnd: 0 }}>
            时区：{record.cronZone || '—'}
          </Tag>
        </Space>
      ),
    },
    {
      title: '未来 3 次触发',
      dataIndex: 'nextRunTimes',
      key: 'nextRunTimes',
      width: 250,
      render: (nextRunTimes: string[] | undefined, record) => {
        const times = nextRunTimes ?? []
        if (times.length === 0) return <Text type="secondary">—</Text>
        const preview = (
          <Space orientation="vertical" size={2}>
            {times.map((time) => (
              <Text key={time} className="mono-num" style={{ fontSize: 12 }}>
                {formatScheduledTime(time, record.cronZone)}
              </Text>
            ))}
          </Space>
        )
        if (record.status === 'PAUSED') {
          return (
            <Space orientation="vertical" size={4}>
              <Tag color="default" style={{ marginInlineEnd: 0 }}>
                配置预览
              </Tag>
              {preview}
            </Space>
          )
        }
        return preview
      },
    },
    {
      title: '目标账号',
      dataIndex: 'targetTokenIds',
      key: 'targetTokenIds',
      render: (ids: string[] | undefined) => {
        const list = ids ?? []
        if (list.length === 0) return <Text type="secondary">—</Text>
        const names = list.map((id) => tokenNameById.get(id) ?? id)
        return (
          <Tooltip title={names.join('、')}>
            <Space size={4} wrap>
              {names.slice(0, 2).map((name, idx) => (
                <Tag key={`${list[idx]}`} style={{ marginInlineEnd: 0 }}>
                  {name}
                </Tag>
              ))}
              {names.length > 2 && <Tag style={{ marginInlineEnd: 0 }}>+{names.length - 2}</Tag>}
            </Space>
          </Tooltip>
        )
      },
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 110,
      render: (status: string | undefined) => <ScheduleStatusTag status={status} />,
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      key: 'updatedAt',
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
      width: 300,
      fixed: narrow ? undefined : 'right',
      render: (_, record) => {
        const id = record.id ?? ''
        const isEnabled = record.status === 'ENABLED'
        const busy =
          pauseMutation.isPending || resumeMutation.isPending || triggerMutation.isPending
        return (
          <Space size={2} wrap>
            <Button
              type="text"
              size="small"
              icon={<EditOutlined />}
              aria-label={`编辑计划 ${id}`}
              onClick={() => openEditor(record)}
            >
              编辑
            </Button>
            {isEnabled ? (
              <Button
                type="text"
                size="small"
                disabled={busy}
                icon={<PauseCircleOutlined />}
                aria-label={`暂停计划 ${id}`}
                onClick={() => pauseMutation.mutate(id)}
              >
                暂停
              </Button>
            ) : (
              <Button
                type="text"
                size="small"
                disabled={busy}
                icon={<PlayCircleOutlined />}
                aria-label={`恢复计划 ${id}`}
                onClick={() => resumeMutation.mutate(id)}
              >
                恢复
              </Button>
            )}
            <Popconfirm
              title="立即触发生成 Run？"
              description="将按当前时间作为计划时间生成一条 PENDING Run。"
              okText="立即触发"
              cancelText="取消"
              onConfirm={() => triggerMutation.mutate(id)}
            >
              <Button
                type="text"
                size="small"
                disabled={busy}
                icon={<ThunderboltOutlined />}
                aria-label={`手动触发计划 ${id}`}
              >
                触发
              </Button>
            </Popconfirm>
            <Popconfirm
              title="确认删除该定时计划？"
              description="删除后不再生成新的 Run，历史 Run 记录保留。"
              okText="确认删除"
              cancelText="取消"
              onConfirm={() => deleteMutation.mutate(id)}
            >
              <Button
                type="text"
                size="small"
                danger
                icon={<DeleteOutlined />}
                aria-label={`删除计划 ${id}`}
              >
                删除
              </Button>
            </Popconfirm>
          </Space>
        )
      },
    },
  ]

  const selectedTargets = Form.useWatch('targetTokenIds', form) ?? []
  const queryError = schedulesQuery.error ?? templatesQuery.error ?? tokensQuery.error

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
          <Space>
            <Text strong>定时计划（{schedules.length}）</Text>
            <Text type="secondary" style={{ fontSize: 13 }}>
              按模板与 cron 编排目标 Token，支持启停与手动触发
            </Text>
          </Space>
          <Space wrap>
            <Button
              icon={<ReloadOutlined />}
              loading={schedulesQuery.isFetching}
              onClick={() => {
                void schedulesQuery.refetch()
                void templatesQuery.refetch()
                void tokensQuery.refetch()
                void groupsQuery.refetch()
              }}
            >
              刷新
            </Button>
            <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>
              新建计划
            </Button>
          </Space>
        </div>
      </Card>

      {templates.length === 0 && !templatesQuery.isPending && (
        <Alert
          type="info"
          showIcon
          title="还没有任务模板"
          description="定时计划必须引用一个任务模板，请先在“任务模板”页创建模板。"
          action={
            <Button size="small" onClick={() => navigate('/tasks/templates')}>
              去创建模板
            </Button>
          }
        />
      )}

      {schedulesQuery.isError && (
        <Alert
          type="error"
          showIcon
          title="加载定时计划失败"
          description={apiErrorMessage(queryError)}
          action={
            <Button size="small" onClick={() => void schedulesQuery.refetch()}>
              重试
            </Button>
          }
        />
      )}

      <Card className="console-card" styles={{ body: { padding: 0 } }}>
        <Table<ScheduledTask>
          rowKey={(r) => r.id ?? ''}
          columns={columns}
          dataSource={schedules}
          loading={schedulesQuery.isPending}
          scroll={{ x: 1320 }}
          pagination={schedules.length > 20 ? { pageSize: 20, showSizeChanger: false } : false}
          locale={{
            emptyText: (
              <Empty description="尚未创建定时计划">
                <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>
                  新建计划
                </Button>
              </Empty>
            ),
          }}
        />
      </Card>

      <Modal
        title={editing ? '编辑定时计划' : '新建定时计划'}
        open={editorOpen}
        onCancel={closeEditor}
        onOk={() => void handleSubmit()}
        confirmLoading={saveMutation.isPending}
        okText="保存"
        cancelText="取消"
        width={600}
        forceRender
      >
        <Form<ScheduleFormValues> form={form} layout="vertical" requiredMark="optional">
          <Form.Item
            name="templateId"
            label="任务模板"
            rules={[{ required: true, message: '请选择任务模板' }]}
          >
            <Select
              placeholder="选择任务模板"
              options={templates.map((t) => ({
                value: t.id ?? '',
                label: `${t.name}（${t.kind}）`,
              }))}
              notFoundContent="暂无模板，请先创建任务模板"
            />
          </Form.Item>
          <Form.Item
            name="cron"
            label="Cron 表达式"
            extra={`6 段格式：秒 分 时 日 月 周，按 ${schedules[0]?.cronZone ?? '服务端配置时区'} 解释；例如 0 0 12 * * * 表示该时区每天 12:00`}
            rules={[
              { required: true, message: '请输入 cron 表达式' },
              {
                validator: (_, value: string | undefined) => {
                  const error = validateCronExpr(value ?? '')
                  return error ? Promise.reject(new Error(error)) : Promise.resolve()
                },
              },
            ]}
          >
            <Input
              className="mono-num"
              maxLength={64}
              placeholder="0 0 12 * * *"
              spellCheck={false}
            />
          </Form.Item>
          <Form.Item
            name="targetTokenIds"
            label={`目标 Token（已选 ${selectedTargets.length} / ${MAX_TARGET_TOKENS}）`}
            rules={[
              { required: true, type: 'array', min: 1, message: '请至少选择一个目标 Token' },
              { type: 'array', max: MAX_TARGET_TOKENS, message: `目标最多 ${MAX_TARGET_TOKENS} 个` },
            ]}
          >
            <Select
              mode="multiple"
              allowClear
              showSearch
              optionFilterProp="label"
              placeholder="选择要执行任务的游戏账号（仅 ACTIVE 可执行）"
              options={tokens.map((token: TokenSummary) => ({
                value: token.id ?? '',
                label: `${token.accountName ?? token.maskedHint} (${token.maskedHint ?? ''})`,
                disabled: token.status !== 'ACTIVE',
              }))}
            />
          </Form.Item>
          {groups.length > 0 && (
            <div style={{ marginTop: -8, marginBottom: 16 }}>
              <Text type="secondary" style={{ fontSize: 13, marginRight: 8 }}>
                按分组快捷勾选：
              </Text>
              <Space size={6} wrap>
                {groups.map((group) => {
                  const groupActiveIds = (group.tokenIds ?? []).filter((id) =>
                    activeTokenIds.has(id),
                  )
                  const allSelected =
                    groupActiveIds.length > 0 &&
                    groupActiveIds.every((id) => selectedTargets.includes(id))
                  return (
                    <Tag.CheckableTag
                      key={group.id}
                      checked={allSelected}
                      onChange={() => toggleGroupTargets(group)}
                    >
                      {group.name}（{groupActiveIds.length}）
                    </Tag.CheckableTag>
                  )
                })}
              </Space>
            </div>
          )}
        </Form>
      </Modal>
    </Space>
  )
}
