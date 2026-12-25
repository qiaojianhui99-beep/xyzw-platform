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
  Grid,
  Input,
  Modal,
  Popconfirm,
  Segmented,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  type TableProps,
} from 'antd'
import { useMemo, useState } from 'react'
import { manualOnly } from '../../utils/batchCatalog'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi, type TaskTemplate } from '../../api/tasks'
import { formatDateTime } from '../../utils/format'
import { apiErrorCode, apiErrorMessage } from '../../utils/request'
import {
  formatConfigSummary,
  GAME_TASK_PRESETS,
  getTemplateConfigBytes,
  MAX_TEMPLATE_CONFIG_BYTES,
  parseTemplateConfig,
  type GameTaskPreset,
} from '../../utils/taskHelpers'
import {
  getTemplateFormSchema,
  hasAdvancedSteps,
  mergeFormFieldIntoConfig,
  validateConfigForForm,
} from '../../utils/templateConfigForm'
import { TemplateConfigFormPanel } from './TemplateConfigFormPanel'

const { Text } = Typography

interface TemplateFormValues {
  name: string
  kind: string
}

type ConfigEditorMode = 'form' | 'json'

function toConfigObject(raw: unknown): Record<string, unknown> {
  if (raw && typeof raw === 'object' && !Array.isArray(raw)) {
    return { ...(raw as Record<string, unknown>) }
  }
  return {}
}

function measureLiveBytes(configText: string): number {
  const trimmed = configText.trim()
  if (!trimmed) return 2
  try {
    const parsed: unknown = JSON.parse(trimmed)
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return getTemplateConfigBytes(parsed as Record<string, unknown>)
    }
  } catch {
    // 非法 JSON 时按原始文本 UTF-8 字节计数
  }
  return new TextEncoder().encode(configText).length
}

const SAVABLE_PRESETS = GAME_TASK_PRESETS.filter((p) => !manualOnly(p.kind))
const DAILY_AND_SINGLE_PRESETS = SAVABLE_PRESETS.filter((p) => p.category !== 'batch')
const BATCH_PRESETS = SAVABLE_PRESETS.filter((p) => p.category === 'batch')

export function TemplatesPage() {
  const narrow = Grid.useBreakpoint().md === false
  const { message, modal } = App.useApp()
  const queryClient = useQueryClient()

  const [editorOpen, setEditorOpen] = useState(false)
  const [editing, setEditing] = useState<TaskTemplate | null>(null)
  const [currentConfig, setCurrentConfig] = useState<Record<string, unknown>>({})
  const [configText, setConfigText] = useState('{}')
  const [configError, setConfigError] = useState<string | null>(null)
  const [configMode, setConfigMode] = useState<ConfigEditorMode>('json')
  const [modeNotice, setModeNotice] = useState<string | null>(null)
  const [isDirty, setIsDirty] = useState(false)
  const [form] = Form.useForm<TemplateFormValues>()
  const watchedKind = Form.useWatch('kind', form) ?? ''

  const templatesQuery = useQuery({
    queryKey: queryKeys.taskTemplates,
    queryFn: () => tasksApi.listTemplates(),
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
      setIsDirty(false)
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
    const initialKind = template?.kind ?? ''
    const initialConfig = toConfigObject(template?.config)
    const compat = validateConfigForForm(initialKind, initialConfig)

    setEditing(template ?? null)
    setCurrentConfig(initialConfig)
    setConfigText(JSON.stringify(initialConfig, null, 2))
    setConfigError(null)
    setIsDirty(false)

    if (compat.ok) {
      setConfigMode('form')
      setModeNotice(null)
    } else {
      setConfigMode('json')
      setModeNotice(compat.code === 'NO_SCHEMA' ? null : compat.reason)
    }

    form.setFieldsValue({
      name: template?.name ?? '',
      kind: initialKind,
    })
    setEditorOpen(true)
  }

  const commitPreset = (preset: GameTaskPreset) => {
    const currentName = form.getFieldValue('name')
    const clonedConfig = JSON.parse(JSON.stringify(preset.config)) as Record<string, unknown>
    form.setFieldsValue({
      name: currentName && String(currentName).trim() ? currentName : preset.defaultName,
      kind: preset.kind,
    })
    setCurrentConfig(clonedConfig)
    setConfigText(JSON.stringify(clonedConfig, null, 2))
    setConfigError(null)
    setModeNotice(null)
    setConfigMode(getTemplateFormSchema(preset.kind) ? 'form' : 'json')
    setIsDirty(true)
  }

  const applyPreset = (preset: GameTaskPreset) => {
    if (isDirty) {
      modal.confirm({
        title: `确认套用预设“${preset.label}”？`,
        content: '当前编辑器有未保存改动，套用预设将重置任务类型与配置内容。',
        okText: '确认套用',
        cancelText: '取消',
        onOk: () => commitPreset(preset),
      })
      return
    }
    commitPreset(preset)
  }

  const closeEditor = () => {
    setEditorOpen(false)
    setEditing(null)
    setConfigError(null)
    setModeNotice(null)
    setIsDirty(false)
  }

  const handleModeChange = (nextMode: ConfigEditorMode) => {
    if (nextMode === configMode) return
    if (nextMode === 'json') {
      setConfigText(JSON.stringify(currentConfig, null, 2))
      setConfigError(null)
      setConfigMode('json')
      return
    }
    // 从高级 JSON 切回表单视图：必须先校验合法性、steps 与字段类型
    const parsed = parseTemplateConfig(configText)
    if (!parsed.ok) {
      setConfigError(parsed.error)
      setModeNotice('JSON 配置存在错误，修复后才可切换至表单视图')
      return
    }
    const compat = validateConfigForForm(watchedKind, parsed.value)
    if (!compat.ok) {
      setCurrentConfig(parsed.value)
      setModeNotice(compat.reason)
      return
    }
    setCurrentConfig(parsed.value)
    setConfigError(null)
    setModeNotice(null)
    setConfigMode('form')
  }

  const handleFormFieldChange = (key: string, value: unknown) => {
    const nextConfig = mergeFormFieldIntoConfig(currentConfig, key, value)
    const nextText = JSON.stringify(nextConfig, null, 2)
    setCurrentConfig(nextConfig)
    setConfigText(nextText)
    setIsDirty(true)
    const parsed = parseTemplateConfig(nextText)
    setConfigError(parsed.ok ? null : parsed.error)
  }

  const handleJsonChange = (nextText: string) => {
    setConfigText(nextText)
    setIsDirty(true)
    const parsed = parseTemplateConfig(nextText)
    if (parsed.ok) {
      setCurrentConfig(parsed.value)
      setConfigError(null)
      if (hasAdvancedSteps(parsed.value)) {
        setModeNotice(
          '检测到高级步骤编排（config.steps），推荐留在高级 JSON 中编辑，表单不会覆盖 steps',
        )
      } else {
        setModeNotice(null)
      }
    } else {
      // 非法 JSON / 非对象 / 超限时保留上一份有效对象并立即提示错误
      setConfigError(parsed.error)
    }
  }

  const handleKindChange = (nextKind: string) => {
    setIsDirty(true)
    if (configMode === 'form') {
      const compat = validateConfigForForm(nextKind, currentConfig)
      if (!compat.ok) {
        setConfigText(JSON.stringify(currentConfig, null, 2))
        setConfigMode('json')
        setModeNotice(compat.code === 'NO_SCHEMA' ? null : compat.reason)
      } else {
        setModeNotice(null)
      }
    }
  }

  const handleSubmit = async () => {
    const values = await form.validateFields()
    const parsed = parseTemplateConfig(configText)
    if (!parsed.ok) {
      setConfigError(parsed.error)
      return
    }
    const steps = parsed.value.steps
    const hasManualStep =
      Array.isArray(steps) &&
      steps.some(
        (s) =>
          typeof (s as { action?: unknown } | null)?.action === 'string' &&
          manualOnly((s as { action: string }).action),
      )
    if (manualOnly(values.kind) || hasManualStep) {
      setConfigError('包含需要逐次确认的功能，请在批量日常页单次执行')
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
      width: 170,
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
      fixed: narrow ? undefined : 'right',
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
  const liveBytes = measureLiveBytes(configText)
  const isOverBytesLimit = liveBytes > MAX_TEMPLATE_CONFIG_BYTES
  const activeSchema = getTemplateFormSchema(watchedKind)
  const effectiveError = configError ?? (liveConfig.ok ? null : liveConfig.error)
  const effectiveMode: ConfigEditorMode =
    configMode === 'form' && activeSchema && !hasAdvancedSteps(currentConfig) ? 'form' : 'json'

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
            <Text strong>任务模板（{templates.length}）</Text>
            <Text type="secondary" style={{ fontSize: 13 }}>
              支持表单可视化与高级 JSON 双向配置，供定时计划引用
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
        okButtonProps={{ disabled: !liveConfig.ok || isOverBytesLimit }}
        okText="保存"
        cancelText="取消"
        width={720}
        forceRender
      >
        <Form<TemplateFormValues>
          form={form}
          layout="vertical"
          requiredMark="optional"
          onValuesChange={() => setIsDirty(true)}
        >
          <Form.Item
            label={`真实游戏业务预设（共 ${SAVABLE_PRESETS.length} 项，点击一键填充）`}
            extra="套用预设会自动填入 Worker 支持的 task kind 与默认参数；有未保存改动时先二次确认"
          >
            <Space orientation="vertical" size={8} style={{ width: '100%' }}>
              <div>
                <Text type="secondary" style={{ fontSize: 12, marginRight: 8 }}>
                  日常与单步：
                </Text>
                <Space size={[6, 6]} wrap>
                  {DAILY_AND_SINGLE_PRESETS.map((preset) => (
                    <Tooltip key={preset.key} title={preset.description}>
                      <Button
                        size="small"
                        type={watchedKind.trim().toLowerCase() === preset.kind ? 'primary' : 'dashed'}
                        onClick={() => applyPreset(preset)}
                      >
                        {preset.label}
                      </Button>
                    </Tooltip>
                  ))}
                </Space>
              </div>
              <div>
                <Text type="secondary" style={{ fontSize: 12, marginRight: 8 }}>
                  批量专项：
                </Text>
                <Space size={[6, 6]} wrap>
                  {BATCH_PRESETS.map((preset) => (
                    <Tooltip key={preset.key} title={preset.description}>
                      <Button
                        size="small"
                        type={watchedKind.trim().toLowerCase() === preset.kind ? 'primary' : 'dashed'}
                        onClick={() => applyPreset(preset)}
                      >
                        {preset.label}
                      </Button>
                    </Tooltip>
                  ))}
                </Space>
              </div>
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
            extra={`任务类型标识（最长 32 字符），内置 ${SAVABLE_PRESETS.length} 类游戏任务支持表单视图`}
          >
            <Input
              maxLength={32}
              showCount
              placeholder="如 daily_signin"
              onChange={(e) => handleKindChange(e.target.value)}
            />
          </Form.Item>

          <Form.Item
            label={
              <Space size={12}>
                <span>任务配置</span>
                <Segmented<ConfigEditorMode>
                  size="small"
                  data-testid="template-config-mode"
                  value={effectiveMode}
                  options={[
                    { label: '表单视图', value: 'form', disabled: !activeSchema },
                    { label: '高级 JSON', value: 'json' },
                  ]}
                  onChange={(value) => handleModeChange(value)}
                />
              </Space>
            }
            required={false}
            validateStatus={effectiveError ? 'error' : undefined}
            help={
              effectiveError ??
              `序列化后上限 64KB（65536 字节），当前 ${liveBytes} 字节${
                effectiveMode === 'form' ? '（未知扩展键在切换和保存时自动保留）' : ''
              }`
            }
          >
            <Space orientation="vertical" size={10} style={{ width: '100%' }}>
              {modeNotice && <Alert type="warning" showIcon title={modeNotice} />}

              {effectiveMode === 'form' && activeSchema ? (
                <TemplateConfigFormPanel
                  schema={activeSchema}
                  config={currentConfig}
                  onChangeField={handleFormFieldChange}
                />
              ) : (
                <Input.TextArea
                  value={configText}
                  onChange={(e) => handleJsonChange(e.target.value)}
                  rows={10}
                  spellCheck={false}
                  style={{ fontFamily: 'var(--font-mono)', fontSize: 13 }}
                  placeholder='{"key":"value"}'
                />
              )}
            </Space>
          </Form.Item>
        </Form>
      </Modal>
    </Space>
  )
}
