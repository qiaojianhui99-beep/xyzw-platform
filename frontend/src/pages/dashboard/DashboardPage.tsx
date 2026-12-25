import {
  AlertOutlined,
  AuditOutlined,
  CalendarOutlined,
  CheckCircleOutlined,
  ClockCircleOutlined,
  ExclamationCircleOutlined,
  KeyOutlined,
  QrcodeOutlined,
  ReloadOutlined,
  RightOutlined,
  SafetyCertificateOutlined,
  ThunderboltOutlined,
  WarningOutlined,
} from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Alert, Button, Card, Col, Empty, Row, Space, Statistic, Tag, Tooltip, Typography } from 'antd'
import { useNavigate } from 'react-router'
import { dashboardApi } from '../../api/dashboard'
import { gameTokensApi } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi } from '../../api/tasks'
import { RunStatusTag } from '../../components/common/StatusTags'
import { useAuthStore } from '../../stores/authStore'
import { deriveDashboardState } from '../../utils/dashboardOverview'
import { formatDateTime } from '../../utils/format'

const { Title, Paragraph, Text } = Typography

type DashboardRun = {
  id?: string
  status?: string
  templateName?: string
  templateKind?: string
  scheduledFor?: string
  unknownStepCount?: number
}

function runStatusTag(status: string | undefined) {
  switch (status) {
    case 'SUCCEEDED':
      return <Tag color="success">成功</Tag>
    case 'FAILED':
      return <Tag color="error">失败</Tag>
    case 'TIMEOUT':
      return <Tag color="warning">超时</Tag>
    case 'CANCELED':
      return <Tag>已取消</Tag>
    case 'RUNNING':
      return <Tag color="processing">运行中</Tag>
    case 'PENDING':
      return <Tag color="gold">排队中</Tag>
    default:
      return <Tag>{status || '未知'}</Tag>
  }
}

export function DashboardPage() {
  const navigate = useNavigate()
  const currentUser = useAuthStore((s) => s.currentUser)
  const isAdmin = currentUser?.roles.includes('ROLE_ADMIN') ?? false

  const overviewQuery = useQuery({
    queryKey: queryKeys.dashboardOverview,
    queryFn: dashboardApi.overview,
    refetchInterval: 30_000,
    retry: false,
  })

  const tokensQuery = useQuery({
    queryKey: queryKeys.tokens,
    queryFn: gameTokensApi.list,
    retry: false,
  })
  const latestBatchQuery = useQuery({
    queryKey: queryKeys.taskRuns('batch', 1, 1),
    queryFn: () => tasksApi.listBatches(1, 1),
    refetchInterval: 30_000,
    retry: false,
  })
  const latestBatch = latestBatchQuery.data?.records?.[0]
  const latestBatchDetail = useQuery({
    queryKey: queryKeys.taskRunDetail(latestBatch?.id ?? ''),
    queryFn: () => tasksApi.getRun(latestBatch!.id!),
    enabled: Boolean(latestBatch?.id),
    refetchInterval: (q) => (['PENDING', 'RUNNING'].includes(q.state.data?.status ?? '') ? 3000 : false),
    retry: false,
  })
  const batchFailed = new Set<string>()
  const batchUnknown = new Set<string>()
  for (const step of latestBatchDetail.data?.steps ?? []) {
    const cp = step.checkpoint as { accounts?: { tokenId: string; status: string }[] } | undefined
    if (!Array.isArray(cp?.accounts)) continue
    for (const entry of cp.accounts) {
      if (entry?.status === 'FAILED') batchFailed.add(entry.tokenId)
      if (entry?.status === 'UNKNOWN') batchUnknown.add(entry.tokenId)
    }
  }
  const failedBatchAccounts = (tokensQuery.data ?? []).flatMap((t) =>
    t.id && t.status === 'ACTIVE' && batchFailed.has(t.id) && !batchUnknown.has(t.id) ? [t.id] : [],
  )

  const overview = overviewQuery.data
  const derived = deriveDashboardState(overview)
  const pendingCount = derived.pendingOrRunning
  const canceledCount = derived.canceledLast24h
  const unknownSteps = derived.unknownSteps
  const unknownRuns = derived.unknownRuns
  const expiredTokens = derived.expiredTokens
  const last24h = overview?.last24Hours
  const recentRuns: DashboardRun[] = overview?.recentRuns ?? []
  const trend = derived.trend
  const unknownRunId = derived.firstUnknownRunId
  const hasAttention = derived.hasAttention

  return (
    <Space orientation="vertical" size={20} style={{ width: '100%' }}>
      <Card className="console-card" styles={{ body: { padding: '20px 24px' } }}>
        <div
          style={{
            display: 'flex',
            flexWrap: 'wrap',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 16,
          }}
        >
          <div>
            <Title level={3} style={{ margin: 0, color: 'var(--color-text-primary)' }}>
              xyzw-helper-v2 控制台
            </Title>
            <Paragraph style={{ margin: '6px 0 0', color: 'var(--color-text-secondary)' }}>
              欢迎回来，{currentUser?.displayName || currentUser?.username}。游戏凭据仅通过微信扫码由服务端 AES-256-GCM 加密托管，浏览器不留存原始 Token。
            </Paragraph>
          </div>
          <Space wrap>
            <Button
              type="primary"
              size="large"
              icon={<ThunderboltOutlined />}
              onClick={() => navigate('/tasks/batch')}
            >
              批量日常
            </Button>
            <Button
              size="large"
              icon={<QrcodeOutlined />}
              onClick={() => navigate('/tokens?action=wechat-qr')}
            >
              微信扫码添加账号
            </Button>
            <Button size="large" icon={<KeyOutlined />} onClick={() => navigate('/tokens')}>
              管理 Token 保险箱
            </Button>
            <Tooltip title="刷新概览">
              <Button
                size="large"
                icon={<ReloadOutlined />}
                aria-label="刷新概览"
                loading={overviewQuery.isFetching}
                onClick={() => {
                  void overviewQuery.refetch()
                  void latestBatchQuery.refetch()
                }}
              />
            </Tooltip>
          </Space>
        </div>
      </Card>

      <Card className="console-card" styles={{ body: { padding: '16px 20px' } }}>
        <Space wrap size={14}>
          <Text strong>最近批量日常</Text>
          {latestBatch?.id ? (
            <>
              <RunStatusTag status={latestBatchDetail.data?.status ?? latestBatch.status} />
              <Text type="secondary">{formatDateTime(latestBatch.scheduledFor)}</Text>
              {latestBatchDetail.data && <Text>失败账号 {batchFailed.size} 个</Text>}
              {batchUnknown.size > 0 && (
                <Text type="warning">另有 {batchUnknown.size} 个账号结果待核实</Text>
              )}
              <Button onClick={() => navigate(`/tasks/runs/${latestBatch.id}`)}>查看本次详情</Button>
              {failedBatchAccounts.length > 0 && (
                <Button
                  onClick={() =>
                    navigate(
                      '/tasks/batch?' +
                        new URLSearchParams(failedBatchAccounts.map((id) => ['account', id])),
                    )
                  }
                >
                  选择失败账号
                </Button>
              )}
            </>
          ) : (
            <Text type="secondary">
              {latestBatchQuery.isPending
                ? '读取中…'
                : latestBatchQuery.isError
                  ? '读取记录失败'
                  : '暂无执行记录'}
            </Text>
          )}
          <Button type="link" onClick={() => navigate('/tasks/runs?taskId=batch')}>
            批量执行历史
          </Button>
        </Space>
      </Card>

      <Row gutter={[16, 16]}>
        <Col xs={24} sm={12} lg={6}>
          <Card className="console-card" loading={overviewQuery.isPending}>
            <Statistic
              title="活跃游戏账号"
              value={overview?.activeTokens ?? 0}
              prefix={<KeyOutlined style={{ color: 'var(--color-accent)' }} />}
              suffix={<Text type="secondary" style={{ fontSize: 13 }}>/ {overview?.totalTokens ?? 0}</Text>}
              styles={{ content: { fontFamily: 'var(--font-mono)', fontVariantNumeric: 'tabular-nums' } }}
            />
          </Card>
        </Col>
        <Col xs={24} sm={12} lg={6}>
          <Card
            className="console-card"
            loading={overviewQuery.isPending}
            hoverable={expiredTokens > 0}
            onClick={() => expiredTokens > 0 && navigate('/tokens?action=renew-expired')}
          >
            <Statistic
              title="过期待续期 Token"
              value={expiredTokens}
              prefix={
                <WarningOutlined
                  style={{ color: expiredTokens > 0 ? 'var(--color-error, #d4380d)' : 'var(--color-accent)' }}
                />
              }
              styles={{
                content: {
                  fontFamily: 'var(--font-mono)',
                  fontVariantNumeric: 'tabular-nums',
                  color: expiredTokens > 0 ? 'var(--color-error, #d4380d)' : undefined,
                },
              }}
            />
          </Card>
        </Col>
        <Col xs={24} sm={12} lg={6}>
          <Card className="console-card" loading={overviewQuery.isPending}>
            <Statistic
              title="启用中定时计划"
              value={overview?.enabledSchedules ?? 0}
              prefix={<CalendarOutlined style={{ color: 'var(--color-success)' }} />}
              suffix={<Text type="secondary" style={{ fontSize: 13 }}>/ {overview?.totalSchedules ?? 0}</Text>}
              styles={{ content: { fontFamily: 'var(--font-mono)', fontVariantNumeric: 'tabular-nums' } }}
            />
          </Card>
        </Col>
        <Col xs={24} sm={12} lg={6}>
          <Card className="console-card" loading={overviewQuery.isPending}>
            <Statistic
              title="近 24 小时 Run"
              value={last24h?.total ?? 0}
              prefix={<ClockCircleOutlined style={{ color: 'var(--color-accent)' }} />}
              styles={{ content: { fontFamily: 'var(--font-mono)', fontVariantNumeric: 'tabular-nums' } }}
            />
            <Text type="secondary" style={{ fontSize: 12 }}>
              <span style={{ whiteSpace: 'nowrap' }}>成功 {last24h?.succeeded ?? 0}</span>
              <span style={{ whiteSpace: 'nowrap' }}> · 失败 {last24h?.failed ?? 0}</span>
              <span style={{ whiteSpace: 'nowrap' }}> · 超时 {last24h?.timeout ?? 0}</span>
              {canceledCount > 0 && (
                <span style={{ whiteSpace: 'nowrap' }}> · 已取消 {canceledCount}</span>
              )}
              {pendingCount > 0 && (
                <span style={{ whiteSpace: 'nowrap' }}> · 进行中 {pendingCount}</span>
              )}
            </Text>
          </Card>
        </Col>
      </Row>

      <Row gutter={[16, 16]}>
        <Col xs={24} lg={10}>
          <Card
            className="console-card"
            title={
              <Space>
                <AlertOutlined />
                <span>异常 / 待处理</span>
              </Space>
            }
            loading={overviewQuery.isPending}
          >
            {!overview ? (
              <Empty description="暂无概览数据" />
            ) : !hasAttention ? (
              <Alert
                type="success"
                showIcon
                icon={<CheckCircleOutlined />}
                title="当前没有待处理的异常"
                description="没有 UNKNOWN 步骤、过期待续期 Token 或近 24 小时失败的 Run。"
              />
            ) : (
              <Space orientation="vertical" size={12} style={{ width: '100%' }}>
                {unknownSteps > 0 && (
                  <Alert
                    type="warning"
                    showIcon
                    icon={<ExclamationCircleOutlined />}
                    title={`${unknownSteps} 个步骤结果 UNKNOWN（涉及 ${unknownRuns} 个 Run）`}
                    description="结果未知的步骤不会自动重发，请先核对游戏内状态再决定下一步。"
                    action={
                      <Button
                        size="small"
                        danger
                        onClick={() =>
                          navigate(unknownRunId ? `/tasks/runs/${unknownRunId}` : '/tasks/runs')
                        }
                      >
                        查看 Run
                      </Button>
                    }
                  />
                )}
                {expiredTokens > 0 && (
                  <Alert
                    type="error"
                    showIcon
                    icon={<WarningOutlined />}
                    title={`${expiredTokens} 个 Token 已过期`}
                    description="请到 Token 保险箱使用微信扫码原地续期，续期会保留账号分组、计划与角色绑定。"
                    action={
                      <Button size="small" onClick={() => navigate('/tokens?action=renew-expired')}>
                        去续期
                      </Button>
                    }
                  />
                )}
                {(last24h?.failed ?? 0) > 0 && (
                  <Alert
                    type="warning"
                    showIcon
                    title={`近 24 小时有 ${last24h?.failed} 条 Run 失败`}
                    description="可查看执行记录并按最近 Run 日志定位原因；UNKNOWN 步骤禁止盲目重试。"
                    action={
                      <Button size="small" onClick={() => navigate('/tasks/runs')}>
                        执行记录
                      </Button>
                    }
                  />
                )}
              </Space>
            )}
          </Card>
        </Col>

        <Col xs={24} lg={14}>
          <Card className="console-card" title="最近 7 天 Run 趋势" loading={overviewQuery.isPending}>
            {trend.length === 0 ? (
              <Empty description="暂无趋势数据" />
            ) : (
              <Space orientation="vertical" size={8} style={{ width: '100%' }}>
                {trend.map((day) => {
                  const { total, succeeded, failed } = day
                  return (
                    <div
                      key={day.date}
                      style={{ display: 'flex', alignItems: 'center', gap: 12, fontSize: 13 }}
                    >
                      <span className="mono-num" style={{ width: 88, color: 'var(--color-text-secondary)' }}>
                        {(day.date ?? '').slice(5)}
                      </span>
                      <div
                        style={{
                          flex: 1,
                          height: 12,
                          borderRadius: 6,
                          background: 'var(--color-surface-muted)',
                          overflow: 'hidden',
                        }}
                      >
                        <div
                          style={{
                            width: `${day.widthPercent}%`,
                            height: '100%',
                            borderRadius: 6,
                            background:
                              failed > 0
                                ? 'linear-gradient(90deg, var(--color-accent) 0%, var(--color-error, #d4380d) 100%)'
                                : 'var(--color-accent)',
                          }}
                        />
                      </div>
                      <span className="mono-num" style={{ width: 150, textAlign: 'right' }}>
                        共 {total} · 成功 {succeeded} · 失败 {failed}
                      </span>
                    </div>
                  )
                })}
              </Space>
            )}
          </Card>
        </Col>
      </Row>

      <Row gutter={[16, 16]}>
        <Col xs={24} lg={16}>
          <Card
            className="console-card"
            title="最近 Run 摘要"
            extra={
              <Button type="link" onClick={() => navigate('/tasks/runs')}>
                全部执行记录
              </Button>
            }
            loading={overviewQuery.isPending}
          >
            {recentRuns.length === 0 ? (
              <Empty description="暂无 Run 记录" />
            ) : (
              <Space orientation="vertical" size={8} style={{ width: '100%' }}>
                {recentRuns.map((run: DashboardRun) => (
                  <div
                    key={run.id}
                    role="button"
                    tabIndex={0}
                    onClick={() => run.id && navigate(`/tasks/runs/${run.id}`)}
                    onKeyDown={(e) => {
                      if ((e.key === 'Enter' || e.key === ' ') && run.id) {
                        navigate(`/tasks/runs/${run.id}`)
                      }
                    }}
                    style={{
                      display: 'flex',
                      alignItems: 'center',
                      justifyContent: 'space-between',
                      gap: 12,
                      padding: '10px 12px',
                      borderRadius: 8,
                      background: 'var(--color-surface-muted)',
                      cursor: run.id ? 'pointer' : 'default',
                    }}
                  >
                    <Space size={10} wrap>
                      {runStatusTag(run.status)}
                      <Text strong>{run.templateName || run.templateKind || '未知模板'}</Text>
                      <Text type="secondary" style={{ fontSize: 12 }}>
                        {run.templateKind}
                      </Text>
                      {(run.unknownStepCount ?? 0) > 0 && (
                        <Tag color="warning">UNKNOWN {run.unknownStepCount}</Tag>
                      )}
                    </Space>
                    <Text type="secondary" className="mono-num" style={{ fontSize: 12 }}>
                      {formatDateTime(run.scheduledFor)}
                    </Text>
                  </div>
                ))}
              </Space>
            )}
          </Card>
        </Col>

        <Col xs={24} lg={8}>
          <Card
            className="console-card"
            title="快捷入口"
            extra={<Tag icon={<SafetyCertificateOutlined />} color="blue">微信扫码唯一入口</Tag>}
          >
            <Space orientation="vertical" size={12} style={{ width: '100%' }}>
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  padding: '10px 12px',
                  borderRadius: 8,
                  background: 'var(--color-surface-muted)',
                }}
              >
                <Space>
                  <QrcodeOutlined style={{ fontSize: 18, color: 'var(--color-accent)' }} />
                  <div>
                    <div style={{ fontWeight: 600 }}>微信扫码导入角色</div>
                    <Text type="secondary" style={{ fontSize: 12 }}>二维码登录 + 密文入库</Text>
                  </div>
                </Space>
                <Button type="link" icon={<RightOutlined />} onClick={() => navigate('/tokens?action=wechat-qr')}>
                  扫码
                </Button>
              </div>

              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  padding: '10px 12px',
                  borderRadius: 8,
                  background: 'var(--color-surface-muted)',
                }}
              >
                <Space>
                  <CalendarOutlined style={{ fontSize: 18, color: 'var(--color-accent)' }} />
                  <div>
                    <div style={{ fontWeight: 600 }}>定时任务与执行记录</div>
                    <Text type="secondary" style={{ fontSize: 12 }}>编排计划、启停并追踪日志</Text>
                  </div>
                </Space>
                <Button type="link" icon={<RightOutlined />} onClick={() => navigate('/tasks/schedules')}>
                  前往
                </Button>
              </div>

              {isAdmin && (
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    padding: '10px 12px',
                    borderRadius: 8,
                    background: 'var(--color-surface-muted)',
                  }}
                >
                  <Space>
                    <AuditOutlined style={{ fontSize: 18, color: 'var(--color-accent)' }} />
                    <div>
                      <div style={{ fontWeight: 600 }}>管理员审计日志</div>
                      <Text type="secondary" style={{ fontSize: 12 }}>追踪改密、Token 与会话操作</Text>
                    </div>
                  </Space>
                  <Button type="link" icon={<RightOutlined />} onClick={() => navigate('/admin/audit-logs')}>
                    进入
                  </Button>
                </div>
              )}
            </Space>
          </Card>
        </Col>
      </Row>

      <Card className="console-card" title="安全基线状态">
        <Space wrap size={16}>
          <Tag icon={<CheckCircleOutlined />} color="success">双 Token 内存托管</Tag>
          <Tag icon={<CheckCircleOutlined />} color="success">凭据零落地</Tag>
          <Tag icon={<CheckCircleOutlined />} color="success">唯一扫码途径</Tag>
          <Text type="secondary" style={{ fontSize: 13 }}>
            Access Token 仅驻留内存，Refresh Token 走 HttpOnly Cookie；普通列表仅返回掩码摘要，明文揭示独立限流并强制写审计。
          </Text>
        </Space>
      </Card>
    </Space>
  )
}
