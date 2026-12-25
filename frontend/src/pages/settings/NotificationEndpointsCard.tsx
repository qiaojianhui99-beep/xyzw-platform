import {
  BellOutlined,
  DeleteOutlined,
  EditOutlined,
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
  Select,
  Space,
  Switch,
  Table,
  Tag,
  Typography,
  type TableProps,
} from 'antd'
import { useMemo, useState } from 'react'
import {
  notificationsApi,
  type NotificationEndpoint,
} from '../../api/notifications'
import { queryKeys } from '../../api/queryKeys'
import { formatDateTime } from '../../utils/format'
import {
  findNotificationKind,
  formatEndpointTarget,
  formatNotificationKind,
  MAX_WEBHOOK_NAME_LENGTH,
  MAX_WEBHOOK_URL_LENGTH,
  NOTIFICATION_KIND_OPTIONS,
  validateWebhookUrlInput,
  type NotificationKindValue,
} from '../../utils/notificationEndpoints'
import { apiErrorMessage } from '../../utils/request'

const { Text } = Typography

interface EndpointFormValues {
  name: string
  kind: NotificationKindValue
  url: string
  enabled: boolean
}

export function NotificationEndpointsCard() {
  const { message } = App.useApp()
  const queryClient = useQueryClient()

  const [modalOpen, setModalOpen] = useState(false)
  const [editing, setEditing] = useState<NotificationEndpoint | null>(null)
  const [togglingId, setTogglingId] = useState<string | null>(null)
  const [form] = Form.useForm<EndpointFormValues>()
  const selectedKind = Form.useWatch('kind', form) ?? 'WECOM'

  const endpointsQuery = useQuery({
    queryKey: queryKeys.notificationEndpoints,
    queryFn: notificationsApi.list,
  })

  const endpoints = useMemo(() => endpointsQuery.data ?? [], [endpointsQuery.data])

  const invalidate = () =>
    queryClient.invalidateQueries({ queryKey: queryKeys.notificationEndpoints })

  const createMutation = useMutation({
    mutationFn: notificationsApi.create,
    onSuccess: async () => {
      form.resetFields()
      setModalOpen(false)
      setEditing(null)
      await invalidate()
      message.success('通知端点已加密保存')
    },
    onError: (error) => message.error(apiErrorMessage(error, '创建通知端点失败')),
  })

  const updateMutation = useMutation({
    mutationFn: ({ id, name, url, enabled }: { id: string; name?: string; url?: string; enabled?: boolean }) =>
      notificationsApi.update(id, {
        ...(name !== undefined ? { name } : {}),
        ...(url ? { url } : {}),
        ...(enabled !== undefined ? { enabled } : {}),
      }),
    onSuccess: async () => {
      form.resetFields()
      setModalOpen(false)
      setEditing(null)
      setTogglingId(null)
      await invalidate()
      message.success('通知端点已更新')
    },
    onError: (error) => {
      setTogglingId(null)
      message.error(apiErrorMessage(error, '更新通知端点失败'))
    },
  })

  const deleteMutation = useMutation({
    mutationFn: notificationsApi.remove,
    onSuccess: async () => {
      await invalidate()
      message.success('通知端点已删除')
    },
    onError: (error) => message.error(apiErrorMessage(error, '删除通知端点失败')),
  })

  const openCreateModal = () => {
    setEditing(null)
    form.setFieldsValue({
      name: '',
      kind: 'WECOM',
      url: '',
      enabled: true,
    })
    setModalOpen(true)
  }

  const openEditModal = (record: NotificationEndpoint) => {
    setEditing(record)
    form.setFieldsValue({
      name: record.name ?? '',
      kind: (findNotificationKind(record.kind)?.value ?? 'WEBHOOK'),
      url: '',
      enabled: record.enabled ?? true,
    })
    setModalOpen(true)
  }

  const closeModal = () => {
    if (createMutation.isPending || updateMutation.isPending) return
    form.resetFields()
    setModalOpen(false)
    setEditing(null)
  }

  const handleSubmit = async () => {
    const values = await form.validateFields()
    const name = values.name.trim()
    const url = (values.url ?? '').trim()
    if (editing?.id) {
      updateMutation.mutate({
        id: editing.id,
        name,
        url: url || undefined,
        enabled: values.enabled,
      })
      return
    }
    createMutation.mutate({
      name,
      kind: values.kind,
      url,
      enabled: values.enabled,
    })
  }

  const handleToggleEnabled = (record: NotificationEndpoint, nextEnabled: boolean) => {
    if (!record.id) return
    setTogglingId(record.id)
    updateMutation.mutate({
      id: record.id,
      enabled: nextEnabled,
    })
  }

  const columns: TableProps<NotificationEndpoint>['columns'] = [
    {
      title: '名称',
      dataIndex: 'name',
      key: 'name',
      render: (name: string | undefined) => <Text strong>{name || '未命名端点'}</Text>,
    },
    {
      title: '通道',
      dataIndex: 'kind',
      key: 'kind',
      width: 120,
      render: (kind: string | undefined) => {
        const meta = findNotificationKind(kind)
        return <Tag color={meta?.color ?? 'default'}>{formatNotificationKind(kind)}</Tag>
      },
    },
    {
      title: '脱敏目标',
      key: 'target',
      render: (_, record) => (
        <Text className="mono-num" style={{ fontSize: 13 }}>
          {formatEndpointTarget(record.targetHost, record.targetHint)}
        </Text>
      ),
    },
    {
      title: '启用',
      dataIndex: 'enabled',
      key: 'enabled',
      width: 90,
      render: (enabled: boolean | undefined, record) => (
        <Switch
          size="small"
          checked={Boolean(enabled)}
          loading={togglingId === record.id}
          aria-label={`启停通知端点 ${record.name ?? ''}`}
          onChange={(checked) => handleToggleEnabled(record, checked)}
        />
      ),
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      key: 'updatedAt',
      width: 180,
      render: (v: string | undefined) => (
        <span className="mono-num" style={{ color: 'var(--color-text-secondary)', fontSize: 13 }}>
          {formatDateTime(v)}
        </span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 150,
      render: (_, record) => (
        <Space size={4}>
          <Button
            type="text"
            size="small"
            icon={<EditOutlined />}
            aria-label={`编辑通知端点 ${record.name ?? ''}`}
            onClick={() => openEditModal(record)}
          >
            编辑
          </Button>
          <Popconfirm
            title="确认删除该通知端点？"
            description="删除后不再向该端点投递任务异常或凭据失效通知。"
            okText="确认删除"
            cancelText="取消"
            onConfirm={() => record.id && deleteMutation.mutate(record.id)}
          >
            <Button
              type="text"
              size="small"
              danger
              icon={<DeleteOutlined />}
              aria-label={`删除通知端点 ${record.name ?? ''}`}
            >
              删除
            </Button>
          </Popconfirm>
        </Space>
      ),
    },
  ]

  const activeKindMeta = findNotificationKind(selectedKind)

  return (
    <>
      <Card
        className="console-card"
        title={
          <Space>
            <BellOutlined style={{ color: 'var(--color-accent)' }} />
            <span>异常告警通知（Webhook）</span>
          </Space>
        }
        extra={
          <Space wrap>
            <Button
              icon={<ReloadOutlined />}
              loading={endpointsQuery.isFetching}
              onClick={() => void endpointsQuery.refetch()}
            >
              刷新
            </Button>
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreateModal}>
              新增通知端点
            </Button>
          </Space>
        }
      >
        <Space orientation="vertical" size={12} style={{ width: '100%' }}>
          <Text type="secondary" style={{ fontSize: 13 }}>
            当定时任务或批量日常出现失败（FAILED）、结果未知（UNKNOWN）或游戏凭据失效（EXPIRED）时自动推送脱敏告警。Webhook 地址由服务端 AES-GCM 加密保存，列表仅显示主机与尾号，永不回显明文地址。
          </Text>

          {endpointsQuery.isError && (
            <Alert
              type="error"
              showIcon
              title="加载通知端点失败"
              description={apiErrorMessage(endpointsQuery.error)}
            />
          )}

          <Table<NotificationEndpoint>
            rowKey={(r) => r.id ?? ''}
            columns={columns}
            dataSource={endpoints}
            loading={endpointsQuery.isPending}
            scroll={{ x: 740 }}
            pagination={false}
            locale={{
              emptyText: (
                <Empty
                  image={Empty.PRESENTED_IMAGE_SIMPLE}
                  description="尚未配置告警 Webhook，点击右上角“新增通知端点”即可接入企微/钉钉/Bark/通用 Webhook"
                />
              ),
            }}
          />
        </Space>
      </Card>

      <Modal
        title={editing ? '编辑通知端点' : '新增通知端点'}
        open={modalOpen}
        onCancel={closeModal}
        onOk={() => void handleSubmit()}
        confirmLoading={createMutation.isPending || updateMutation.isPending}
        okText="保存"
        cancelText="取消"
        width={540}
        destroyOnHidden
      >
        <Form<EndpointFormValues>
          form={form}
          layout="vertical"
          requiredMark="optional"
          initialValues={{ kind: 'WECOM', enabled: true }}
        >
          <Form.Item
            name="name"
            label="端点名称"
            rules={[
              { required: true, whitespace: true, message: '请输入端点名称' },
              { max: MAX_WEBHOOK_NAME_LENGTH, message: `最长 ${MAX_WEBHOOK_NAME_LENGTH} 字符` },
            ]}
          >
            <Input maxLength={MAX_WEBHOOK_NAME_LENGTH} placeholder="如 运维群企微告警" />
          </Form.Item>

          <Form.Item
            name="kind"
            label="通知通道"
            rules={[{ required: true, message: '请选择通知通道' }]}
          >
            <Select
              disabled={Boolean(editing)}
              options={NOTIFICATION_KIND_OPTIONS.map((item) => ({
                value: item.value,
                label: item.label,
              }))}
            />
          </Form.Item>

          <Form.Item
            name="url"
            label={editing ? '更新 Webhook 地址（可选）' : 'Webhook 地址（仅提交时加密，不回显）'}
            extra={
              editing
                ? `当前目标：${formatEndpointTarget(editing.targetHost, editing.targetHint)}。留空表示保持原加密地址不变；填入新 https:// 地址将覆盖原地址。`
                : '仅允许公网 https:// 地址，服务端会执行 SSRF 校验并加密保存，后续界面只显示主机与尾号。'
            }
            rules={[
              {
                validator: async (_, value: string | undefined) => {
                  const err = validateWebhookUrlInput(value ?? '', !editing)
                  if (err) throw new Error(err)
                },
              },
            ]}
          >
            <Input.Password
              maxLength={MAX_WEBHOOK_URL_LENGTH}
              autoComplete="off"
              placeholder={activeKindMeta?.placeholder ?? 'https://hooks.example.com/alerts'}
            />
          </Form.Item>

          <Form.Item name="enabled" label="启用推送" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </>
  )
}
