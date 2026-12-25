import {
  CheckCircleOutlined,
  ClockCircleOutlined,
  DeleteOutlined,
  EditOutlined,
  ExclamationCircleOutlined,
  EyeOutlined,
  FolderOutlined,
  QrcodeOutlined,
  ReloadOutlined,
  SearchOutlined,
  UserOutlined,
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
  Popover,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  type TableProps,
} from 'antd'
import { useEffect, useMemo, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { gameTokensApi, type TokenSummary } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { useGamePreferences } from '../../stores/gamePreferences'
import { formatDateTime } from '../../utils/format'
import { apiErrorMessage } from '../../utils/request'
import { TokenGroupsDrawer } from './TokenGroupsDrawer'
import { TokenRevealModal } from './TokenRevealModal'
import { TokenRolesDrawer } from './TokenRolesDrawer'
import { WechatQrModal } from './WechatQrModal'

const { Text } = Typography

function renderStatusTag(status?: string) {
  if (status === 'ACTIVE') {
    return (
      <Tag icon={<CheckCircleOutlined />} color="success">
        活跃
      </Tag>
    )
  }
  if (status === 'EXPIRED') {
    return (
      <Tag icon={<ExclamationCircleOutlined />} color="warning">
        已过期
      </Tag>
    )
  }
  return (
    <Tag icon={<ClockCircleOutlined />} color="default">
      {status || '未知'}
    </Tag>
  )
}

function RoleSummary({ id }: { id: string }) {
  const roles = useQuery({ queryKey: queryKeys.tokenRoles(id), queryFn: () => gameTokensApi.listRoles(id) })
  if (roles.isPending) return <>读取中…</>
  if (roles.isError) return <>角色信息读取失败</>
  if (!roles.data.length) return <>未关联角色</>
  return (
    <div style={{ maxWidth: 230, maxHeight: 200, overflow: 'auto', overflowWrap: 'anywhere' }}>
      {roles.data.map((r) => (
        <div key={r.id}>
          {r.server || '未知区服'} · {r.nickname || r.roleKey}
        </div>
      ))}
    </div>
  )
}

export function TokensPage() {
  const prefs = useGamePreferences()
  const navigate = useNavigate()
  const mobile = Grid.useBreakpoint().md === false
  const [selected, setSelected] = useState<string[]>([])
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const [searchParams, setSearchParams] = useSearchParams()

  const [keyword, setKeyword] = useState('')
  const [selectedGroupId, setSelectedGroupId] = useState<string>('ALL')
  const [qrOpen, setQrOpen] = useState(() => searchParams.get('action') === 'wechat-qr')
  const [renewToken, setRenewToken] = useState<TokenSummary | null>(null)
  const [groupsOpen, setGroupsOpen] = useState(false)
  const [rolesToken, setRolesToken] = useState<TokenSummary | null>(null)
  const [revealToken, setRevealToken] = useState<TokenSummary | null>(null)
  const [editingToken, setEditingToken] = useState<TokenSummary | null>(null)
  const [editForm] = Form.useForm<{ accountName: string }>()

  useEffect(() => {
    if (searchParams.get('action') === 'wechat-qr') {
      const next = new URLSearchParams(searchParams)
      next.delete('action')
      setSearchParams(next, { replace: true })
    }
  }, [searchParams, setSearchParams])

  const tokensQuery = useQuery({
    queryKey: queryKeys.tokens,
    queryFn: gameTokensApi.list,
  })

  const groupsQuery = useQuery({
    queryKey: queryKeys.tokenGroups,
    queryFn: gameTokensApi.listGroups,
  })

  const updateMutation = useMutation({
    mutationFn: ({ id, platform, accountName }: { id: string; platform: string; accountName: string }) =>
      gameTokensApi.update(id, { platform, accountName }),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.tokens })
      message.success('账号名称已更新')
      setEditingToken(null)
    },
    onError: (error) => message.error(apiErrorMessage(error, '更新账号失败')),
  })

  const deleteMutation = useMutation({
    mutationFn: (id: string) => gameTokensApi.remove(id),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.tokens }),
        queryClient.invalidateQueries({ queryKey: queryKeys.tokenGroups }),
      ])
      message.success('账号已软删除（可通过微信扫码重新导入）')
    },
    onError: (error) => message.error(apiErrorMessage(error, '删除账号失败')),
  })

  const tokens = useMemo(() => tokensQuery.data ?? [], [tokensQuery.data])
  const groups = useMemo(() => groupsQuery.data ?? [], [groupsQuery.data])

  // P8-3.4：从 Dashboard「过期待续期」跳转后，派生首个 EXPIRED Token 并直接打开续期弹窗
  const autoRenewToken = useMemo(() => {
    if (searchParams.get('action') !== 'renew-expired') return null
    return tokens.find((t) => t.status === 'EXPIRED') ?? null
  }, [searchParams, tokens])
  const activeRenewToken = renewToken ?? autoRenewToken

  const groupsByTokenId = useMemo(() => {
    const map = new Map<string, string[]>()
    for (const group of groups) {
      for (const tid of group.tokenIds ?? []) {
        const list = map.get(tid) ?? []
        list.push(group.name ?? '')
        map.set(tid, list)
      }
    }
    return map
  }, [groups])

  const filteredTokens = useMemo(() => {
    const q = keyword.trim().toLowerCase()
    const groupMemberSet =
      selectedGroupId === 'ALL'
        ? null
        : new Set(groups.find((g) => g.id === selectedGroupId)?.tokenIds ?? [])
    return tokens.filter((t) => {
      if (groupMemberSet && !groupMemberSet.has(t.id ?? '')) {
        return false
      }
      if (!q) return true
      return (
        (t.accountName ?? '').toLowerCase().includes(q)
        || (prefs.notes?.[t.id ?? ''] ?? '').toLowerCase().includes(q)
        || (t.maskedHint ?? '').toLowerCase().includes(q)
        || (t.platform ?? '').toLowerCase().includes(q)
      )
    })
  }, [tokens, groups, selectedGroupId, keyword, prefs.notes])

  const openEditModal = (token: TokenSummary) => {
    setEditingToken(token)
    editForm.setFieldsValue({ accountName: token.accountName ?? '' })
  }

  const targets = selected.filter((id) => tokens.some((t) => t.id === id && t.status === 'ACTIVE'))
  const columns: TableProps<TokenSummary>['columns'] = [
    {
      title: '账号名称',
      dataIndex: 'accountName',
      key: 'accountName',
      render: (name: string | undefined, record) => (
        <Space orientation="vertical" size={2}>
          <Text strong>{name}</Text>
          {record.id && (
            <Typography.Text
              type="secondary"
              style={{ fontSize: 12 }}
              editable={{
                text: prefs.notes?.[record.id] ?? '',
                maxLength: 60,
                tooltip: '修改本机备注',
                onChange: (value) =>
                  prefs.update({ notes: { ...prefs.notes, [record.id!]: value.trim() } }),
              }}
            >
              {prefs.notes?.[record.id] || '添加本机备注'}
            </Typography.Text>
          )}
          <Space wrap size={8}>
            {record.id && (
              <Popover trigger="click" content={<RoleSummary id={record.id} />}>
                <Button size="small" type="link" style={{ padding: 0 }}>
                  查看区服
                </Button>
              </Popover>
            )}
            {record.id && record.status === 'ACTIVE' && (
              <>
                <Link to={'/tasks/batch?account=' + encodeURIComponent(record.id)}>批量日常</Link>
                <Link to={'/game-features?account=' + encodeURIComponent(record.id)}>游戏功能</Link>
              </>
            )}
          </Space>
          <Space size={4} wrap>
            <Tag color="green" style={{ marginInlineEnd: 0 }}>
              {record.platform === 'wechat' ? '微信扫码' : record.platform}
            </Tag>
            {(groupsByTokenId.get(record.id ?? '') ?? []).map((gName) => (
              <Tag key={gName} style={{ marginInlineEnd: 0 }}>
                {gName}
              </Tag>
            ))}
          </Space>
        </Space>
      ),
    },
    {
      title: '凭据摘要',
      dataIndex: 'maskedHint',
      key: 'maskedHint',
      width: 160,
      render: (hint: string | undefined) => (
        <Text className="mono-num" style={{ fontSize: 13 }}>
          {hint || '****'}
        </Text>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 100,
      render: (status: string | undefined) => renderStatusTag(status),
    },
    {
      title: '最近使用时间',
      dataIndex: 'lastUsedAt',
      key: 'lastUsedAt',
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
      width: 320,
      fixed: mobile ? undefined : 'right',
      render: (_, record) => (
        <Space size={4}>
          {record.status === 'EXPIRED' && (
            <Tooltip title="微信扫码续期，保留原 Token、分组与计划绑定">
              <Button
                type="text"
                size="small"
                icon={<QrcodeOutlined />}
                onClick={() => setRenewToken(record)}
              >
                微信扫码续期
              </Button>
            </Tooltip>
          )}
          <Tooltip title="管理关联角色">
            <Button
              type="text"
              size="small"
              icon={<UserOutlined />}
              onClick={() => setRolesToken(record)}
            >
              角色
            </Button>
          </Tooltip>
          {record.status === 'ACTIVE' && (
            <>
              <Tooltip title="重命名账号">
                <Button
                  type="text"
                  size="small"
                  aria-label={`编辑 ${record.accountName}`}
                  icon={<EditOutlined />}
                  onClick={() => openEditModal(record)}
                />
              </Tooltip>
              <Tooltip title="受限查看明文（写审计）">
                <Button
                  type="text"
                  size="small"
                  aria-label={`查看 ${record.accountName} 明文`}
                  icon={<EyeOutlined />}
                  onClick={() => setRevealToken(record)}
                />
              </Tooltip>
            </>
          )}
          <Popconfirm
            title="确认软删除该账号？"
            description="删除后该账号将从列表、分组与计划目标中隐藏，后续可重新通过微信扫码导入。"
            okText="确认删除"
            cancelText="取消"
            onConfirm={() => record.id && deleteMutation.mutate(record.id)}
          >
            <Tooltip title="软删除账号">
              <Button
                type="text"
                size="small"
                danger
                aria-label={`删除 ${record.accountName}`}
                icon={<DeleteOutlined />}
              />
            </Tooltip>
          </Popconfirm>
        </Space>
      ),
    },
  ]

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
            <Input
              allowClear
              prefix={<SearchOutlined />}
              placeholder="搜索账号名或掩码摘要"
              value={keyword}
              onChange={(e) => setKeyword(e.target.value)}
              style={{ width: 240 }}
            />
            <Select
              value={selectedGroupId}
              onChange={setSelectedGroupId}
              style={{ width: 180 }}
              options={[
                { label: `全部分组 (${tokens.length})`, value: 'ALL' },
                ...groups.map((g) => ({
                  label: `${g.name} (${g.tokenIds?.length ?? 0})`,
                  value: g.id ?? '',
                })),
              ]}
            />
          </Space>

          <Space wrap>
            <Button
              disabled={!targets.length || targets.length > 100}
              onClick={() =>
                navigate('/tasks/batch?' + new URLSearchParams(targets.map((id) => ['account', id])))
              }
            >
              批量日常（{targets.length}）
            </Button>
            {targets.length > 0 && <Button onClick={() => setSelected([])}>清空选择</Button>}
            <Button icon={<FolderOutlined />} onClick={() => setGroupsOpen(true)}>
              分组管理（{groups.length}）
            </Button>
            <Button
              icon={<ReloadOutlined />}
              loading={tokensQuery.isFetching}
              onClick={() => {
                void tokensQuery.refetch()
                void groupsQuery.refetch()
              }}
            >
              刷新
            </Button>
            <Button type="primary" icon={<QrcodeOutlined />} onClick={() => setQrOpen(true)}>
              微信扫码添加账号
            </Button>
          </Space>
        </div>
      </Card>

      {tokensQuery.isError && (
        <Alert
          type="error"
          showIcon
          title="加载账号列表失败"
          description={apiErrorMessage(tokensQuery.error)}
          action={
            <Button size="small" onClick={() => void tokensQuery.refetch()}>
              重试
            </Button>
          }
        />
      )}

      <Card className="console-card" styles={{ body: { padding: 0 } }}>
        <Table<TokenSummary>
          rowKey={(r) => r.id ?? ''}
          columns={columns}
          dataSource={filteredTokens}
          loading={tokensQuery.isPending}
          rowSelection={{
            selectedRowKeys: targets,
            preserveSelectedRowKeys: true,
            getCheckboxProps: (t) => ({
              disabled: t.status !== 'ACTIVE',
              'aria-label': '选择 ' + t.accountName,
            }),
            onChange: (keys) => {
              if (keys.length > 100) {
                message.warning('一次最多选择 100 个账号')
                return
              }
              setSelected(keys.map(String))
            },
          }}
          scroll={{ x: 1000 }}
          pagination={filteredTokens.length > 20 ? { pageSize: 20, showSizeChanger: false } : false}
          locale={{
            emptyText: (
              <Empty
                description={
                  tokens.length === 0
                    ? '尚未添加游戏账号，请使用微信扫码登录获取'
                    : '没有匹配的账号'
                }
              >
                {tokens.length === 0 && (
                  <Button type="primary" icon={<QrcodeOutlined />} onClick={() => setQrOpen(true)}>
                    微信扫码添加账号
                  </Button>
                )}
              </Empty>
            ),
          }}
        />
      </Card>

      <WechatQrModal
        open={qrOpen || Boolean(activeRenewToken)}
        targetTokenId={activeRenewToken?.id}
        targetAccountName={activeRenewToken?.accountName}
        onClose={() => {
          setQrOpen(false)
          setRenewToken(null)
          if (searchParams.has('action')) {
            const next = new URLSearchParams(searchParams)
            next.delete('action')
            setSearchParams(next, { replace: true })
          }
        }}
      />

      <TokenGroupsDrawer
        open={groupsOpen}
        onClose={() => setGroupsOpen(false)}
        groups={groups}
        tokens={tokens}
      />

      <TokenRolesDrawer token={rolesToken} onClose={() => setRolesToken(null)} />

      <TokenRevealModal token={revealToken} onClose={() => setRevealToken(null)} />

      <Modal
        title="编辑账号名称"
        open={Boolean(editingToken)}
        onCancel={() => setEditingToken(null)}
        onOk={() =>
          void editForm.validateFields().then((vals) => {
            if (!editingToken?.id) return
            updateMutation.mutate({
              id: editingToken.id,
              platform: editingToken.platform || 'wechat',
              accountName: vals.accountName.trim(),
            })
          })
        }
        confirmLoading={updateMutation.isPending}
        okText="保存"
        cancelText="取消"
        width={420}
        destroyOnHidden
      >
        <Form form={editForm} layout="vertical" requiredMark="optional">
          <Form.Item
            name="accountName"
            label="账号名称"
            rules={[{ required: true, message: '请输入账号名称' }]}
          >
            <Input maxLength={128} placeholder="如 主力号-1-1001" />
          </Form.Item>
        </Form>
      </Modal>
    </Space>
  )
}
