import {
  AuditOutlined,
  CalendarOutlined,
  CheckCircleOutlined,
  FileTextOutlined,
  FolderOutlined,
  KeyOutlined,
  QrcodeOutlined,
  RightOutlined,
  SafetyCertificateOutlined,
} from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Button, Card, Col, Row, Space, Statistic, Tag, Typography } from 'antd'
import { useNavigate } from 'react-router'
import { gameTokensApi } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi } from '../../api/tasks'
import { useAuthStore } from '../../stores/authStore'

const { Title, Paragraph, Text } = Typography

export function DashboardPage() {
  const navigate = useNavigate()
  const currentUser = useAuthStore((s) => s.currentUser)
  const isAdmin = currentUser?.roles.includes('ROLE_ADMIN') ?? false

  const tokensQuery = useQuery({
    queryKey: queryKeys.tokens,
    queryFn: gameTokensApi.list,
    retry: false,
  })
  const groupsQuery = useQuery({
    queryKey: queryKeys.tokenGroups,
    queryFn: gameTokensApi.listGroups,
    retry: false,
  })
  const templatesQuery = useQuery({
    queryKey: queryKeys.taskTemplates,
    queryFn: tasksApi.listTemplates,
    retry: false,
  })
  const schedulesQuery = useQuery({
    queryKey: queryKeys.scheduledTasks,
    queryFn: tasksApi.listScheduled,
    retry: false,
  })

  const tokens = tokensQuery.data ?? []
  const activeTokens = tokens.filter((t) => t.status === 'ACTIVE').length
  const groups = groupsQuery.data ?? []
  const templates = templatesQuery.data ?? []
  const schedules = schedulesQuery.data ?? []
  const enabledSchedules = schedules.filter((t) => t.status === 'ENABLED').length

  return (
    <Space direction="vertical" size={20} style={{ width: '100%' }}>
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
              icon={<QrcodeOutlined />}
              onClick={() => navigate('/tokens?action=wechat-qr')}
            >
              微信扫码添加账号
            </Button>
            <Button size="large" icon={<KeyOutlined />} onClick={() => navigate('/tokens')}>
              管理 Token 保险箱
            </Button>
          </Space>
        </div>
      </Card>

      <Row gutter={[16, 16]}>
        <Col xs={24} sm={12} lg={6}>
          <Card className="console-card" loading={tokensQuery.isPending}>
            <Statistic
              title="活跃游戏账号"
              value={activeTokens}
              prefix={<KeyOutlined style={{ color: 'var(--color-accent)' }} />}
              suffix={<Text type="secondary" style={{ fontSize: 13 }}>/ {tokens.length}</Text>}
              valueStyle={{ fontFamily: 'var(--font-mono)', fontVariantNumeric: 'tabular-nums' }}
            />
          </Card>
        </Col>
        <Col xs={24} sm={12} lg={6}>
          <Card className="console-card" loading={groupsQuery.isPending}>
            <Statistic
              title="账号分组"
              value={groups.length}
              prefix={<FolderOutlined style={{ color: 'var(--color-accent)' }} />}
              valueStyle={{ fontFamily: 'var(--font-mono)', fontVariantNumeric: 'tabular-nums' }}
            />
          </Card>
        </Col>
        <Col xs={24} sm={12} lg={6}>
          <Card className="console-card" loading={templatesQuery.isPending}>
            <Statistic
              title="任务模板"
              value={templates.length}
              prefix={<FileTextOutlined style={{ color: 'var(--color-accent)' }} />}
              valueStyle={{ fontFamily: 'var(--font-mono)', fontVariantNumeric: 'tabular-nums' }}
            />
          </Card>
        </Col>
        <Col xs={24} sm={12} lg={6}>
          <Card className="console-card" loading={schedulesQuery.isPending}>
            <Statistic
              title="启用中定时计划"
              value={enabledSchedules}
              prefix={<CalendarOutlined style={{ color: 'var(--color-success)' }} />}
              suffix={<Text type="secondary" style={{ fontSize: 13 }}>/ {schedules.length}</Text>}
              valueStyle={{ fontFamily: 'var(--font-mono)', fontVariantNumeric: 'tabular-nums' }}
            />
          </Card>
        </Col>
      </Row>

      <Row gutter={[16, 16]}>
        <Col xs={24} lg={14}>
          <Card
            className="console-card"
            title="快捷入口"
            extra={<Tag icon={<SafetyCertificateOutlined />} color="blue">微信扫码唯一入口</Tag>}
          >
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  padding: '12px 14px',
                  borderRadius: 8,
                  background: 'var(--color-surface-muted)',
                }}
              >
                <Space>
                  <QrcodeOutlined style={{ fontSize: 18, color: 'var(--color-accent)' }} />
                  <div>
                    <div style={{ fontWeight: 600 }}>微信扫码导入游戏角色</div>
                    <Text type="secondary" style={{ fontSize: 12 }}>
                      服务端直接完成二维码登录、角色解析与密文入库，零明文暴露
                    </Text>
                  </div>
                </Space>
                <Button type="link" icon={<RightOutlined />} onClick={() => navigate('/tokens?action=wechat-qr')}>
                  立即扫码
                </Button>
              </div>

              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  padding: '12px 14px',
                  borderRadius: 8,
                  background: 'var(--color-surface-muted)',
                }}
              >
                <Space>
                  <CalendarOutlined style={{ fontSize: 18, color: 'var(--color-accent)' }} />
                  <div>
                    <div style={{ fontWeight: 600 }}>定时任务与执行记录</div>
                    <Text type="secondary" style={{ fontSize: 12 }}>
                      按模板编排定时计划、随时启停并追踪 Run 步骤日志
                    </Text>
                  </div>
                </Space>
                <Button type="link" icon={<RightOutlined />} onClick={() => navigate('/tasks/schedules')}>
                  前往查看
                </Button>
              </div>

              {isAdmin && (
                <div
                  style={{
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    padding: '12px 14px',
                    borderRadius: 8,
                    background: 'var(--color-surface-muted)',
                  }}
                >
                  <Space>
                    <AuditOutlined style={{ fontSize: 18, color: 'var(--color-accent)' }} />
                    <div>
                      <div style={{ fontWeight: 600 }}>管理员审计日志</div>
                      <Text type="secondary" style={{ fontSize: 12 }}>
                        追踪账号改密、Token 导入/揭示/删除与会话踢人记录
                      </Text>
                    </div>
                  </Space>
                  <Button type="link" icon={<RightOutlined />} onClick={() => navigate('/admin/audit-logs')}>
                    进入审计
                  </Button>
                </div>
              )}
            </Space>
          </Card>
        </Col>

        <Col xs={24} lg={10}>
          <Card className="console-card" title="安全基线状态">
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              <div>
                <Tag icon={<CheckCircleOutlined />} color="success">双 Token 内存托管</Tag>
                <Text type="secondary" style={{ fontSize: 13 }}>
                  Access Token 仅驻留内存，Refresh Token 走 HttpOnly Cookie
                </Text>
              </div>
              <div>
                <Tag icon={<CheckCircleOutlined />} color="success">凭据零落地</Tag>
                <Text type="secondary" style={{ fontSize: 13 }}>
                  普通列表仅返回掩码摘要；明文揭示独立限流并强制写审计
                </Text>
              </div>
              <div>
                <Tag icon={<CheckCircleOutlined />} color="success">唯一扫码途径</Tag>
                <Text type="secondary" style={{ fontSize: 13 }}>
                  已舍弃手动粘贴、URL、手机号与 BIN 导入，全部经微信扫码获取
                </Text>
              </div>
            </Space>
          </Card>
        </Col>
      </Row>
    </Space>
  )
}
