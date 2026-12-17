import { DeleteOutlined, EditOutlined, PlusOutlined, UserOutlined } from '@ant-design/icons'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  App,
  Button,
  Drawer,
  Form,
  Input,
  Modal,
  Popconfirm,
  Space,
  Table,
  Tag,
  type TableProps,
} from 'antd'
import { useState } from 'react'
import {
  gameTokensApi,
  type GameRole,
  type GameRolePayload,
  type TokenSummary,
} from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { apiErrorMessage } from '../../utils/request'

interface TokenRolesDrawerProps {
  token: TokenSummary | null
  onClose: () => void
}

export function TokenRolesDrawer({ token, onClose }: TokenRolesDrawerProps) {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const [editing, setEditing] = useState<GameRole | null>(null)
  const [modalOpen, setModalOpen] = useState(false)
  const [form] = Form.useForm<GameRolePayload>()

  const tokenId = token?.id ?? ''

  const rolesQuery = useQuery({
    queryKey: queryKeys.tokenRoles(tokenId),
    queryFn: () => gameTokensApi.listRoles(tokenId),
    enabled: Boolean(tokenId),
  })

  const saveMutation = useMutation({
    mutationFn: async (values: GameRolePayload) => {
      if (editing?.id) {
        return gameTokensApi.updateRole(tokenId, editing.id, values)
      }
      return gameTokensApi.createRole(tokenId, values)
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.tokenRoles(tokenId) })
      message.success(editing ? '角色已更新' : '角色已添加')
      setModalOpen(false)
      setEditing(null)
      form.resetFields()
    },
    onError: (error) => message.error(apiErrorMessage(error, '保存角色失败')),
  })

  const deleteMutation = useMutation({
    mutationFn: (roleId: string) => gameTokensApi.deleteRole(tokenId, roleId),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.tokenRoles(tokenId) })
      message.success('角色已删除')
    },
    onError: (error) => message.error(apiErrorMessage(error, '删除角色失败')),
  })

  const openCreate = () => {
    setEditing(null)
    form.resetFields()
    setModalOpen(true)
  }

  const openEdit = (role: GameRole) => {
    setEditing(role)
    form.setFieldsValue({
      roleKey: role.roleKey ?? '',
      nickname: role.nickname ?? '',
      server: role.server ?? '',
    })
    setModalOpen(true)
  }

  const columns: TableProps<GameRole>['columns'] = [
    {
      title: '角色标识 (roleKey)',
      dataIndex: 'roleKey',
      key: 'roleKey',
      render: (v: string | undefined) => <span className="mono-num">{v}</span>,
    },
    {
      title: '昵称',
      dataIndex: 'nickname',
      key: 'nickname',
      render: (v: string | undefined) => v || '—',
    },
    {
      title: '区服',
      dataIndex: 'server',
      key: 'server',
      render: (v: string | undefined) => (v ? <Tag>{v}</Tag> : '—'),
    },
    {
      title: '操作',
      key: 'actions',
      width: 100,
      render: (_, record) => (
        <Space size={4}>
          <Button
            type="text"
            size="small"
            aria-label="编辑角色"
            icon={<EditOutlined />}
            onClick={() => openEdit(record)}
          />
          <Popconfirm
            title="删除该角色记录？"
            okText="删除"
            cancelText="取消"
            onConfirm={() => record.id && deleteMutation.mutate(record.id)}
          >
            <Button
              type="text"
              size="small"
              danger
              aria-label="删除角色"
              icon={<DeleteOutlined />}
            />
          </Popconfirm>
        </Space>
      ),
    },
  ]

  return (
    <Drawer
      title={
        <Space>
          <UserOutlined style={{ color: 'var(--color-accent)' }} />
          <span>关联角色 · {token?.accountName ?? ''}</span>
        </Space>
      }
      open={Boolean(token)}
      onClose={onClose}
      width={560}
      extra={
        <Button type="primary" size="small" icon={<PlusOutlined />} onClick={openCreate}>
          新增角色
        </Button>
      }
    >
      <Table<GameRole>
        rowKey={(r) => r.id ?? r.roleKey ?? ''}
        size="small"
        loading={rolesQuery.isPending}
        dataSource={rolesQuery.data ?? []}
        columns={columns}
        pagination={false}
        locale={{ emptyText: '该账号下暂无角色记录' }}
      />

      <Modal
        title={editing ? '编辑角色' : '新增角色'}
        open={modalOpen}
        onCancel={() => {
          setModalOpen(false)
          setEditing(null)
        }}
        onOk={() => void form.validateFields().then((vals) => saveMutation.mutate(vals))}
        confirmLoading={saveMutation.isPending}
        okText="保存"
        cancelText="取消"
        width={420}
        destroyOnHidden
      >
        <Form<GameRolePayload> form={form} layout="vertical" requiredMark="optional">
          <Form.Item
            name="roleKey"
            label="角色标识（roleKey）"
            rules={[{ required: true, message: '请输入角色标识' }]}
          >
            <Input maxLength={64} placeholder="如 10012345" />
          </Form.Item>
          <Form.Item name="nickname" label="角色昵称">
            <Input maxLength={128} placeholder="可选" />
          </Form.Item>
          <Form.Item name="server" label="区服">
            <Input maxLength={64} placeholder="如 100服" />
          </Form.Item>
        </Form>
      </Modal>
    </Drawer>
  )
}
