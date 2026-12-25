import { DisconnectOutlined, TeamOutlined } from '@ant-design/icons'
import { useMutation } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Card,
  Input,
  Popconfirm,
  Space,
  Tag,
  Typography,
} from 'antd'
import { useState } from 'react'
import { useNavigate } from 'react-router'
import { adminApi } from '../../api/admin'
import { apiErrorMessage } from '../../utils/request'
import { isUuid } from '../../utils/taskHelpers'

const { Text } = Typography

export function AdminUsersPage() {
  const { message } = App.useApp()
  const navigate = useNavigate()
  const [userId, setUserId] = useState('')
  const trimmed = userId.trim()
  const validUuid = isUuid(trimmed)

  const kickMutation = useMutation({
    mutationFn: (targetId: string) => adminApi.kickUser(targetId),
    onSuccess: () => {
      message.success('已强制该用户全端下线（已写入审计 KICK_USER）')
      setUserId('')
    },
    onError: (error) => message.error(apiErrorMessage(error, '踢人失败')),
  })

  return (
    <Space orientation="vertical" size={16} style={{ width: '100%' }}>
      <Card
        className="console-card"
        title={
          <Space>
            <TeamOutlined style={{ color: 'var(--color-accent)' }} />
            <span>用户会话管控</span>
          </Space>
        }
      >
        <Space orientation="vertical" size={14} style={{ maxWidth: 640, width: '100%' }}>
          <Alert
            type="warning"
            showIcon
            title="高风险操作"
            description="踢人将立即使目标用户的全部登录会话失效（含 Refresh Token），并写入审计日志（KICK_USER）。用户 ID 可从审计日志的 userId 列获取。"
            action={
              <Button size="small" onClick={() => navigate('/admin/audit-logs')}>
                查看审计日志
              </Button>
            }
          />

          <div>
            <Text strong style={{ display: 'block', marginBottom: 6 }}>
              目标用户 ID（UUID）
            </Text>
            <Space.Compact style={{ width: '100%' }}>
              <Input
                value={userId}
                onChange={(e) => setUserId(e.target.value)}
                placeholder="00000000-0000-0000-0000-000000000000"
                className="mono-num"
                allowClear
                status={trimmed && !validUuid ? 'error' : undefined}
              />
              <Popconfirm
                title="确认强制该用户全端下线？"
                description="该用户所有终端的刷新会话将立即失效，需重新登录。"
                okText="确认踢下线"
                cancelText="取消"
                disabled={!validUuid}
                onConfirm={() => kickMutation.mutate(trimmed)}
              >
                <Button
                  danger
                  type="primary"
                  icon={<DisconnectOutlined />}
                  disabled={!validUuid}
                  loading={kickMutation.isPending}
                >
                  强制全端下线
                </Button>
              </Popconfirm>
            </Space.Compact>
            {trimmed && !validUuid && (
              <Text type="danger" style={{ fontSize: 12, display: 'block', marginTop: 4 }}>
                请输入合法的 UUID 格式用户 ID
              </Text>
            )}
          </div>

          <Space size={6} wrap>
            <Tag color="blue">DELETE /api/v1/admin/users/{'{userId}'}/sessions</Tag>
            <Text type="secondary" style={{ fontSize: 12 }}>
              接口受 ROLE_ADMIN 权限控制
            </Text>
          </Space>
        </Space>
      </Card>
    </Space>
  )
}
