import { ReloadOutlined, SearchOutlined } from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import {
  Alert,
  App,
  AutoComplete,
  Button,
  Card,
  DatePicker,
  Input,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
  type TableProps,
} from 'antd'
import { useMemo, useState } from 'react'
import { adminApi, type AuditLogItem, type AuditLogQuery } from '../../api/admin'
import { queryKeys } from '../../api/queryKeys'
import { formatDateTime } from '../../utils/format'
import { apiErrorMessage } from '../../utils/request'
import { isUuid } from '../../utils/taskHelpers'

const { RangePicker } = DatePicker
const { Text } = Typography
const PAGE_SIZE = 20

const KNOWN_ACTIONS = [
  'LOGIN_FAILURE_LOCKED',
  'PASSWORD_CHANGE',
  'KICK_USER',
  'TOKEN_IMPORT',
  'TOKEN_REVEAL',
  'TOKEN_DELETE',
  'TOKEN_EXPIRED',
  'TOKEN_CREDENTIAL_ROTATED',
]

function actionColor(action?: string): string {
  switch (action) {
    case 'TOKEN_REVEAL':
      return 'warning'
    case 'TOKEN_DELETE':
    case 'KICK_USER':
      return 'error'
    case 'PASSWORD_CHANGE':
      return 'purple'
    case 'TOKEN_IMPORT':
    case 'TOKEN_CREDENTIAL_ROTATED':
      return 'success'
    case 'TOKEN_EXPIRED':
      return 'warning'
    case 'LOGIN_FAILURE_LOCKED':
      return 'volcano'
    default:
      return 'default'
  }
}

function detailSummary(detail: unknown): string {
  if (detail === null || detail === undefined) return '—'
  try {
    return JSON.stringify(detail)
  } catch {
    return '—'
  }
}

export function AuditLogsPage() {
  const { message } = App.useApp()

  const [actionInput, setActionInput] = useState('')
  const [userIdInput, setUserIdInput] = useState('')
  const [rangeStrings, setRangeStrings] = useState<[string, string] | null>(null)
  const [rangeKey, setRangeKey] = useState(0)
  const [queryParams, setQueryParams] = useState<AuditLogQuery>({ page: 1, size: PAGE_SIZE })

  const auditQuery = useQuery({
    queryKey: queryKeys.auditLogs({ ...queryParams }),
    queryFn: () => adminApi.listAuditLogs(queryParams),
  })

  const records = useMemo(() => auditQuery.data?.records ?? [], [auditQuery.data])
  const total = auditQuery.data?.total ?? 0

  const applyFilters = () => {
    const userId = userIdInput.trim()
    if (userId && !isUuid(userId)) {
      message.warning('用户 ID 须为合法 UUID')
      return
    }
    let from: string | undefined
    let to: string | undefined
    if (rangeStrings) {
      const parsedFrom = new Date(rangeStrings[0].replace(' ', 'T'))
      const parsedTo = new Date(rangeStrings[1].replace(' ', 'T'))
      if (!Number.isNaN(parsedFrom.getTime())) from = parsedFrom.toISOString()
      if (!Number.isNaN(parsedTo.getTime())) to = parsedTo.toISOString()
    }
    if (from && to && new Date(from).getTime() >= new Date(to).getTime()) {
      message.warning('时间范围的开始时间必须早于结束时间')
      return
    }
    setQueryParams({
      page: 1,
      size: PAGE_SIZE,
      action: actionInput.trim() || undefined,
      userId: userId || undefined,
      from,
      to,
    })
  }

  const resetFilters = () => {
    setActionInput('')
    setUserIdInput('')
    setRangeStrings(null)
    setRangeKey((k) => k + 1)
    setQueryParams({ page: 1, size: PAGE_SIZE })
  }

  const columns: TableProps<AuditLogItem>['columns'] = [
    {
      title: '时间',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 185,
      render: (v: string | undefined) => (
        <span className="mono-num" style={{ color: 'var(--color-text-secondary)', fontSize: 13 }}>
          {formatDateTime(v)}
        </span>
      ),
    },
    {
      title: '动作',
      dataIndex: 'action',
      key: 'action',
      width: 300,
      render: (action: string | undefined) => (
        <Tooltip title={action || '—'}>
          <Tag
            color={actionColor(action)}
            style={{
              display: 'inline-block',
              maxWidth: '100%',
              marginInlineEnd: 0,
              overflow: 'hidden',
              textOverflow: 'ellipsis',
              verticalAlign: 'middle',
              whiteSpace: 'nowrap',
            }}
          >
            {action || '—'}
          </Tag>
        </Tooltip>
      ),
    },
    {
      title: '用户 ID',
      dataIndex: 'userId',
      key: 'userId',
      width: 220,
      render: (userId: string | undefined) => (
        <Tooltip title={userId ?? '系统/未登录'}>
          <Text className="mono-num" style={{ display: 'block', maxWidth: '100%', fontSize: 12 }} ellipsis>
            {userId || '—'}
          </Text>
        </Tooltip>
      ),
    },
    {
      title: '目标',
      key: 'target',
      width: 220,
      render: (_, record) => (
        <div style={{ minWidth: 0, maxWidth: '100%' }}>
          <Text
            style={{ display: 'block', maxWidth: '100%', fontSize: 13 }}
            ellipsis={{ tooltip: record.targetType }}
          >
            {record.targetType || '—'}
          </Text>
          <Text
            type="secondary"
            className="mono-num"
            style={{ display: 'block', maxWidth: '100%', fontSize: 12 }}
            ellipsis={{ tooltip: record.targetId }}
          >
            {record.targetId || '—'}
          </Text>
        </div>
      ),
    },
    {
      title: 'IP',
      dataIndex: 'ip',
      key: 'ip',
      width: 140,
      render: (ip: string | undefined) => (
        <Text
          className="mono-num"
          style={{ display: 'block', maxWidth: '100%', fontSize: 12 }}
          ellipsis={{ tooltip: ip }}
        >
          {ip || '—'}
        </Text>
      ),
    },
    {
      title: '详情',
      dataIndex: 'detail',
      key: 'detail',
      width: 240,
      ellipsis: true,
      render: (detail: unknown) => {
        const summary = detailSummary(detail)
        return (
          <Tooltip title={summary}>
            <Text
              className="mono-num"
              style={{
                display: 'block',
                maxWidth: '100%',
                fontSize: 12,
                color: 'var(--color-text-secondary)',
              }}
            >
              {summary}
            </Text>
          </Tooltip>
        )
      },
    },
  ]

  return (
    <Space orientation="vertical" size={16} style={{ width: '100%' }}>
      <Card className="console-card" styles={{ body: { padding: '16px 20px' } }}>
        <Space wrap size={12}>
          <AutoComplete
            value={actionInput}
            onChange={setActionInput}
            options={KNOWN_ACTIONS.map((action) => ({ value: action }))}
            placeholder="动作（如 TOKEN_REVEAL）"
            style={{ width: 220 }}
            allowClear
          />
          <Input
            value={userIdInput}
            onChange={(e) => setUserIdInput(e.target.value)}
            placeholder="用户 ID（UUID）"
            style={{ width: 300 }}
            allowClear
          />
          <RangePicker
            key={rangeKey}
            showTime
            onChange={(_, dateStrings) => {
              const [from, to] = dateStrings
              setRangeStrings(from && to ? [from, to] : null)
            }}
            placeholder={['开始时间', '结束时间']}
          />
          <Button type="primary" icon={<SearchOutlined />} onClick={applyFilters}>
            查询
          </Button>
          <Button onClick={resetFilters}>重置</Button>
          <Button
            icon={<ReloadOutlined />}
            loading={auditQuery.isFetching}
            onClick={() => void auditQuery.refetch()}
          >
            刷新
          </Button>
        </Space>
      </Card>

      {auditQuery.isError && (
        <Alert
          type="error"
          showIcon
          title="加载审计日志失败"
          description={apiErrorMessage(auditQuery.error)}
          action={
            <Button size="small" onClick={() => void auditQuery.refetch()}>
              重试
            </Button>
          }
        />
      )}

      <Card className="console-card" styles={{ body: { padding: 0 } }}>
        <Table<AuditLogItem>
          rowKey={(r) => String(r.id ?? '')}
          columns={columns}
          dataSource={records}
          loading={auditQuery.isPending}
          scroll={{ x: 1350 }}
          expandable={{
            rowExpandable: (record) => record.detail !== null && record.detail !== undefined,
            expandedRowRender: (record) => (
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
                {JSON.stringify(record.detail, null, 2)}
                {record.requestId ? `\nrequestId: ${record.requestId}` : ''}
              </pre>
            ),
          }}
          pagination={{
            current: queryParams.page ?? 1,
            pageSize: queryParams.size ?? PAGE_SIZE,
            total,
            showSizeChanger: false,
            showTotal: (count) => `共 ${count} 条`,
            onChange: (page) => setQueryParams((prev) => ({ ...prev, page })),
          }}
          locale={{ emptyText: '没有匹配的审计记录' }}
        />
      </Card>
    </Space>
  )
}
