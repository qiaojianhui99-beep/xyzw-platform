import {
  DeleteOutlined,
  EditOutlined,
  FileTextOutlined,
  PlusOutlined,
  ReloadOutlined,
} from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Card,
  Empty,
  Form,
  Input,
  Modal,
  Popconfirm,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  type TableProps,
} from 'antd'
import { useMemo, useState } from 'react'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi, type TaskTemplate } from '../../api/tasks'
import { formatDateTime } from '../../utils/format'
import { apiErrorCode, apiErrorMessage } from '../../utils/request'
import {
  formatConfigSummary,
  GAME_TASK_PRESETS,
  parseTemplateConfig,
  type GameTaskPreset,
} from '../../utils/taskHelpers'

const { Text } = Typography

interface TemplateFormValues {
  name: string
  kind: string
}

export function TemplatesPage() {
  const { message } = App.useApp()
  const queryClient = useQueryClient()

  const [editorOpen, setEditorOpen] = useState(false)
  const [editing, setEditing] = useState<TaskTemplate | null>(null)
  const [configText, setConfigText] = useState('{}')
  const [configError, setConfigError] = useState<string | null>(null)
  const [form] = Form.useForm<TemplateFormValues>()

  const templatesQuery = useQuery({
    queryKey: queryKeys.taskTemplates,
    queryFn: tasksApi.listTemplates,
  })

  const templates = useMemo(() => templatesQuery.data ?? [], [templatesQuery.data])

  const saveMutation = useMutation({
    mutationFn: async ({
      id,
      name,
      kind,
      config,
    }: {
      id?: string
      name: string
      kind: string
      config: Record<string, unknown>
    }) => {
      const payload = { name, kind, config }
      return id ? tasksApi.updateTemplate(id, payload) : tasksApi.createTemplate(payload)
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.taskTemplates })
      message.success(editing ? '任务模板已更新' : '任务模板已创建')
      setEditorOpen(false)
      setEditing(null)
    },
    onError: (error) => message.error(apiErrorMessage(error, '保存任务模板失败')),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => tasksApi.deleteTemplate(id),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.taskTemplates })
      message.success('任务模板已删除')
    },
    onError: (error) => {
      if (apiErrorCode(error) === 'TASK_TEMPLATE_IN_USE') {
        message.warning('该模板仍被定时计划引用，请先删除或改绑相关计划后再删除')
        return
      }
      message.error(apiErrorMessage(error, '删除任务模板失败'))
    },
  })

  const openEditor = (template?: TaskTemplate) => {
    setEditing(template ?? null)
    setConfigError(null)
    setConfigText(
      template ? JSON.stringify(template.config ?? {}, null, 2) : '{}',
    )
    form.setFieldsValue({
      name: template?.name ?? '',
      kind: template?.kind ?? '',
    })
    setEditorOpen(true)
  }

  const applyPreset = (preset: GameTaskPreset) => {
    const currentName = form.getFieldValue('name')
    form.setFieldsValue({
      name: currentName && String(currentName).trim() ? currentName : preset.defaultName,
      kind: preset.kind,
    })
    setConfigText(JSON.stringify(preset.config, null, 2))
    setConfigError(null)
  }

  const closeEditor = () => {
    setEditorOpen(false)
    setEditing(null)
    setConfigError(null)
  }

  const handleSubmit = async () => {
    const values = await form.validateFields()
    const parsed = parseTemplateConfig(configText)
    if (!parsed.ok) {
      setConfigError(parsed.error)
      return
    }
    setConfigError(null)
    saveMutation.mutate({
      id: editing?.id,
      name: values.name.trim(),
      kind: values.kind.trim(),
      config: parsed.value,
    })
  }

  const columns: TableProps<TaskTemplate>['columns'] = [
    {
      title: '模板名称',
      dataIndex: 'name',
      key: 'name',
      render: (name: string | undefined) => (
        <Space size={8}>
          <FileTextOutlined style={{ color: 'var(--color-accent)' }} />
          <Text strong>{name}</Text>
        </Space>
      ),
    },
    {
      title: '任务类型',
      dataIndex: 'kind',
      key: 'kind',
      width: 160,
      render: (kind: string | undefined) => <Tag color="blue">{kind}</Tag>,
    },
    {
      title: '配置摘要',
      dataIndex: 'config',
      key: 'config',
      ellipsis: true,
      render: (config: unknown) => {
        const summary = formatConfigSummary(config)
        return (
          <Tooltip title={summary}>
            <Text className="mono-num" style={{ fontSize: 13, color: 'var(--color-text-secondary)' }}>
              {summary}
            </Text>
          </Tooltip>
        )
      },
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
      width: 160,
      fixed: 'right',
      render: (_, record) => (
        <Space size={4}>
          <Tooltip title="编辑模板">
            <Button
              type="text"
              size="small"
              aria-label={`编辑 ${record.name}`}
              icon={<EditOutlined />}
              onClick={() => openEditor(record)}
            >
              编辑
            </Button>
          </Tooltip>
          <Popconfirm
            title="确认删除该模板？"
            description="若仍被定时计划引用，服务端会拒绝删除（409）。"
            okText="确认删除"
            cancelText="取消"
            onConfirm={() => record.id && deleteMutation.mutate(record.id)}
          >
            <Button
              type="text"
              size="small"
              danger
              aria-label={`删除 ${record.name}`}
              icon={<DeleteOutlined />}
            >
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ]

  const liveConfig = parseTemplateConfig(configText)
  const configBytes = liveConfig.ok
    ? new TextEncoder().encode(JSON.stringify(liveConfig.value)).length
    : null

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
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
            <Text strong>任务模板（{templates.length}）</Text>
            <Text type="secondary" style={{ fontSize: 13 }}>
              定义任务类型与 JSON 配置，供定时计划引用
            </Text>
          </Space>
          <Space wrap>
            <Button
              icon={<ReloadOutlined />}
              loading={templatesQuery.isFetching}
              onClick={() => void templatesQuery.refetch()}
            >
              刷新
            </Button>
            <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>
              新建模板
            </Button>
          </Space>
        </div>
      </Card>

      {templatesQuery.isError && (
        <Alert
          type="error"
          showIcon
          title="加载任务模板失败"
          description={apiErrorMessage(templatesQuery.error)}
          action={
            <Button size="small" onClick={() => void templatesQuery.refetch()}>
              重试
            </Button>
          }
        />
      )}

      <Card className="console-card" styles={{ body: { padding: 0 } }}>
        <Table<TaskTemplate>
          rowKey={(r) => r.id ?? ''}
          columns={columns}
          dataSource={templates}
          loading={templatesQuery.isPending}
          scroll={{ x: 760 }}
          pagination={templates.length > 20 ? { pageSize: 20, showSizeChanger: false } : false}
          locale={{
            emptyText: (
              <Empty description="尚未创建任务模板">
                <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>
                  新建模板
                </Button>
              </Empty>
            ),
          }}
        />
      </Card>

      <Modal
        title={editing ? '编辑任务模板' : '新建任务模板'}
        open={editorOpen}
        onCancel={closeEditor}
        onOk={() => void handleSubmit()}
        confirmLoading={saveMutation.isPending}
        okText="保存"
        cancelText="取消"
        width={560}
        forceRender
      >
        <Form<TemplateFormValues> form={form} layout="vertical" requiredMark="optional">
          <Form.Item
            label="真实游戏业务预设（一键填充）"
            extra="点击预设快速填入 Worker 支持的游戏会话任务类型与推荐参数，保存后可直接在定时计划中触发执行"
          >
            <Space size={[6, 6]} wrap>
              {GAME_TASK_PRESETS.map((preset) => (
                <Tooltip key={preset.key} title={preset.description}>
                  <Button
                    size="small"
                    type="dashed"
                    onClick={() => applyPreset(preset)}
                  >
                    {preset.label}
                  </Button>
                </Tooltip>
              ))}
            </Space>
          </Form.Item>
          <Form.Item
            name="name"
            label="模板名称"
            rules={[{ required: true, whitespace: true, message: '请输入模板名称' }]}
          >
            <Input maxLength={128} showCount placeholder="如 每日签到" />
          </Form.Item>
          <Form.Item
            name="kind"
            label="任务类型"
            rules={[{ required: true, whitespace: true, message: '请输入任务类型' }]}
            extra="任务类型标识（最长 32 字符），如 daily_signin、club_battle"
          >
            <Input maxLength={32} showCount placeholder="如 daily_signin" />
          </Form.Item>
          <Form.Item
            label="任务配置（JSON 对象）"
            required={false}
            validateStatus={configError ? 'error' : undefined}
            help={
              configError ??
              `序列化后上限 64KB${configBytes !== null ? `，当前 ${configBytes} 字节` : ''}`
            }
          >
            <Input.TextArea
              value={configText}
              onChange={(e) => {
                setConfigText(e.target.value)
                setConfigError(null)
              }}
              rows={8}
              spellCheck={false}
              style={{ fontFamily: 'var(--font-mono)', fontSize: 13 }}
              placeholder='{"key":"value"}'
            />
          </Form.Item>
        </Form>
      </Modal>
    </Space>
  )
}
