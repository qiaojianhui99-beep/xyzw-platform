import { DeleteOutlined, FolderAddOutlined, PlusOutlined } from '@ant-design/icons'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import {
  App,
  Button,
  Card,
  Checkbox,
  Drawer,
  Empty,
  Input,
  Popconfirm,
  Space,
  Tag,
  Typography,
} from 'antd'
import { useState } from 'react'
import { gameTokensApi, type TokenGroup, type TokenSummary } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { apiErrorMessage } from '../../utils/request'

const { Text } = Typography

interface TokenGroupsDrawerProps {
  open: boolean
  onClose: () => void
  groups: TokenGroup[]
  tokens: TokenSummary[]
}

export function TokenGroupsDrawer({ open, onClose, groups, tokens }: TokenGroupsDrawerProps) {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const [newName, setNewName] = useState('')
  const [busyKey, setBusyKey] = useState<string | null>(null)

  const createMutation = useMutation({
    mutationFn: (name: string) => gameTokensApi.createGroup(name),
    onSuccess: async () => {
      setNewName('')
      await queryClient.invalidateQueries({ queryKey: queryKeys.tokenGroups })
      message.success('分组已创建')
    },
    onError: (error) => message.error(apiErrorMessage(error, '创建分组失败')),
  })

  const deleteMutation = useMutation({
    mutationFn: (groupId: string) => gameTokensApi.deleteGroup(groupId),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: queryKeys.tokenGroups })
      message.success('分组已删除（账号本身不受影响）')
    },
    onError: (error) => message.error(apiErrorMessage(error, '删除分组失败')),
  })

  const handleToggleMember = async (groupId: string, tokenId: string, checked: boolean) => {
    const key = `${groupId}:${tokenId}`
    setBusyKey(key)
    try {
      if (checked) {
        await gameTokensApi.addGroupMember(groupId, tokenId)
      } else {
        await gameTokensApi.removeGroupMember(groupId, tokenId)
      }
      await queryClient.invalidateQueries({ queryKey: queryKeys.tokenGroups })
    } catch (error) {
      message.error(apiErrorMessage(error, '更新分组成员失败'))
    } finally {
      setBusyKey(null)
    }
  }

  const handleCreate = () => {
    const trimmed = newName.trim()
    if (!trimmed) {
      message.warning('请输入分组名称')
      return
    }
    createMutation.mutate(trimmed)
  }

  return (
    <Drawer
      title={
        <Space>
          <FolderAddOutlined style={{ color: 'var(--color-accent)' }} />
          <span>账号分组管理</span>
        </Space>
      }
      open={open}
      onClose={onClose}
      size={500}
    >
      <Space orientation="vertical" size={16} style={{ width: '100%' }}>
        <Space.Compact style={{ width: '100%' }}>
          <Input
            value={newName}
            onChange={(e) => setNewName(e.target.value)}
            placeholder="输入新分组名称（如 主力号 / 小号）"
            maxLength={64}
            onPressEnter={handleCreate}
          />
          <Button
            type="primary"
            icon={<PlusOutlined />}
            loading={createMutation.isPending}
            onClick={handleCreate}
          >
            新建分组
          </Button>
        </Space.Compact>

        {groups.length === 0 ? (
          <Empty description="暂无账号分组，可先创建一个用于批量任务筛选" />
        ) : (
          groups.map((group) => {
            const memberSet = new Set(group.tokenIds ?? [])
            const gid = group.id ?? ''
            return (
              <Card
                key={gid}
                size="small"
                title={
                  <Space>
                    <span>{group.name}</span>
                    <Tag>{memberSet.size} 个账号</Tag>
                  </Space>
                }
                extra={
                  <Popconfirm
                    title="删除此分组？"
                    description="仅删除分组本身，不会删除组内游戏账号。"
                    okText="删除"
                    cancelText="取消"
                    onConfirm={() => deleteMutation.mutate(gid)}
                  >
                    <Button
                      type="text"
                      danger
                      size="small"
                      aria-label={`删除分组 ${group.name}`}
                      icon={<DeleteOutlined />}
                    />
                  </Popconfirm>
                }
              >
                {tokens.length === 0 ? (
                  <Text type="secondary" style={{ fontSize: 12 }}>
                    当前没有可绑定的活跃账号
                  </Text>
                ) : (
                  <Space orientation="vertical" size={6} style={{ width: '100%' }}>
                    {tokens.map((t) => {
                      const tid = t.id ?? ''
                      const checked = memberSet.has(tid)
                      return (
                        <Checkbox
                          key={tid}
                          checked={checked}
                          disabled={busyKey === `${gid}:${tid}`}
                          onChange={(e) => void handleToggleMember(gid, tid, e.target.checked)}
                        >
                          <Space size={8}>
                            <span>{t.accountName}</span>
                            <Text type="secondary" className="mono-num" style={{ fontSize: 12 }}>
                              {t.maskedHint}
                            </Text>
                          </Space>
                        </Checkbox>
                      )
                    })}
                  </Space>
                )}
              </Card>
            )
          })
        )}
      </Space>
    </Drawer>
  )
}
