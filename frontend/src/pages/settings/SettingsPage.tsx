import {
  CloudSyncOutlined,
  DeleteOutlined,
  EyeOutlined,
  LockOutlined,
  PlusOutlined,
  ReloadOutlined,
  SyncOutlined,
  UserOutlined,
} from '@ant-design/icons'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Card,
  Descriptions,
  Switch,
  Segmented,
  Form,
  Input,
  Modal,
  Popconfirm,
  Space,
  Table,
  Tag,
  Typography,
  type TableProps,
} from 'antd'
import { useMemo, useState } from 'react'
import { useGamePreferences } from '../../stores/gamePreferences'
import { authApi } from '../../api/auth'
import { queryKeys } from '../../api/queryKeys'
import { storageApi, type UserStorageMeta } from '../../api/storage'
import { useAuthStore } from '../../stores/authStore'
import { useUiStore } from '../../stores/uiStore'
import { formatDateTime } from '../../utils/format'
import { apiErrorCode, apiErrorMessage, broadcastAuth } from '../../utils/request'
import {
  USER_PREFERENCES_KEY,
  buildUserPreferences,
  extractUserPreferences,
  resetStorageKey,
  retrySaveWithServerVersion,
  saveStorageKey,
  validateStorageKey,
  type StorageEntryLike,
} from '../../utils/storageSync'
import { NotificationEndpointsCard } from './NotificationEndpointsCard'

const { Text } = Typography

interface PasswordFormValues {
  oldPassword: string
  newPassword: string
  confirmPassword: string
}

type ConflictScope = 'prefs' | 'generic'

type ConflictState =
  | {
      kind: 'save'
      key: string
      localValue: unknown
      serverEntry: StorageEntryLike
      scope: ConflictScope
    }
  | {
      kind: 'delete'
      key: string
      serverEntry: StorageEntryLike
      scope: ConflictScope
    }

function parseJsonInput(text: string): { ok: true; value: unknown } | { ok: false; error: string } {
  try {
    return { ok: true, value: JSON.parse(text) }
  } catch {
    return { ok: false, error: '值必须是合法的 JSON 文本' }
  }
}

export function SettingsPage() {
  const { message } = App.useApp()
  const queryClient = useQueryClient()

  const prefs = useGamePreferences()
  const currentUser = useAuthStore((s) => s.currentUser)
  const setAuth = useAuthStore((s) => s.setAuth)
  const themeMode = useUiStore((s) => s.themeMode)
  const sidebarCollapsed = useUiStore((s) => s.sidebarCollapsed)
  const setThemeMode = useUiStore((s) => s.setThemeMode)
  const setSidebarCollapsed = useUiStore((s) => s.setSidebarCollapsed)

  const [passwordForm] = Form.useForm<PasswordFormValues>()
  const [changingPassword, setChangingPassword] = useState(false)

  const [syncingPrefs, setSyncingPrefs] = useState(false)
  const [conflict, setConflict] = useState<ConflictState | null>(null)
  const [conflictBusy, setConflictBusy] = useState(false)

  const [editorOpen, setEditorOpen] = useState(false)
  const [editorMode, setEditorMode] = useState<'create' | 'edit'>('create')
  const [editorKey, setEditorKey] = useState('')
  const [editorValueText, setEditorValueText] = useState('{}')
  const [editorVersion, setEditorVersion] = useState(0)
  const [editorError, setEditorError] = useState<string | null>(null)
  const [editorSaving, setEditorSaving] = useState(false)
  const [editorLoadingKey, setEditorLoadingKey] = useState<string | null>(null)

  const prefsQuery = useQuery({
    queryKey: queryKeys.userStorageKey(USER_PREFERENCES_KEY),
    queryFn: async (): Promise<StorageEntryLike | null> => {
      try {
        return await storageApi.get(USER_PREFERENCES_KEY)
      } catch (error) {
        if (apiErrorCode(error) === 'STORAGE_NOT_FOUND') return null
        throw error
      }
    },
  })

  const metaQuery = useQuery({
    queryKey: queryKeys.userStorageMeta,
    queryFn: storageApi.listMeta,
  })

  const metaList = useMemo(() => metaQuery.data ?? [], [metaQuery.data])

  const cloudEntry = prefsQuery.data ?? null
  const cloudVersion = cloudEntry?.version ?? 0
  const cloudPrefs = extractUserPreferences(cloudEntry?.value)
  const hasCloudPrefs =
    Boolean(cloudEntry)
    && (cloudPrefs.themeMode !== undefined || cloudPrefs.sidebarCollapsed !== undefined)

  const invalidateStorage = async (key?: string) => {
    await queryClient.invalidateQueries({ queryKey: queryKeys.userStorageMeta })
    if (key) {
      await queryClient.invalidateQueries({ queryKey: queryKeys.userStorageKey(key) })
    }
  }

  // ---------- 修改密码 ----------
  const handlePasswordChange = async () => {
    const values = await passwordForm.validateFields()
    setChangingPassword(true)
    try {
      const payload = await authApi.changePassword({
        oldPassword: values.oldPassword,
        newPassword: values.newPassword,
      })
      setAuth(payload)
      broadcastAuth('token', payload)
      message.success('密码已修改，当前会话保持可用，其他终端已下线')
      passwordForm.resetFields()
    } catch (error) {
      message.error(apiErrorMessage(error, '密码修改失败'))
    } finally {
      setChangingPassword(false)
    }
  }

  // ---------- 偏好云同步 ----------
  const handleSyncPrefs = async () => {
    setSyncingPrefs(true)
    try {
      const localValue = { ...buildUserPreferences(themeMode, sidebarCollapsed),
        nickname: prefs.nickname, notifyOnFinish: prefs.notifyOnFinish }
      const outcome = await saveStorageKey(
        storageApi,
        USER_PREFERENCES_KEY,
        localValue,
        cloudVersion,
      )
      if (outcome.status === 'saved') {
        await invalidateStorage(USER_PREFERENCES_KEY)
        message.success('本地偏好已同步到云端')
      } else {
        setConflict({
          kind: 'save',
          key: USER_PREFERENCES_KEY,
          localValue,
          serverEntry: outcome.serverEntry,
          scope: 'prefs',
        })
      }
    } catch (error) {
      message.error(apiErrorMessage(error, '同步偏好失败'))
    } finally {
      setSyncingPrefs(false)
    }
  }

  const handleRestorePrefs = () => {
    if (!cloudEntry) return
    if (cloudPrefs.themeMode) setThemeMode(cloudPrefs.themeMode)
    if (typeof cloudPrefs.sidebarCollapsed === 'boolean') {
      setSidebarCollapsed(cloudPrefs.sidebarCollapsed)
    }
    const saved = cloudEntry.value as { nickname?: unknown; notifyOnFinish?: unknown } | undefined
    if (typeof saved?.nickname === 'string') prefs.update({ nickname: saved.nickname.slice(0, 32) })
    if (typeof saved?.notifyOnFinish === 'boolean') prefs.update({ notifyOnFinish: saved.notifyOnFinish })
    message.success('已从云端恢复本地偏好')
  }

  const handleResetCloudPrefs = async () => {
    try {
      const outcome = await resetStorageKey(storageApi, USER_PREFERENCES_KEY, cloudVersion)
      if (outcome.status === 'deleted') {
        await invalidateStorage(USER_PREFERENCES_KEY)
        message.success('云端偏好已重置')
      } else {
        setConflict({
          kind: 'delete',
          key: USER_PREFERENCES_KEY,
          serverEntry: outcome.serverEntry,
          scope: 'prefs',
        })
      }
    } catch (error) {
      message.error(apiErrorMessage(error, '重置云端偏好失败'))
    }
  }

  // ---------- 通用存储键 ----------
  const openCreateEditor = () => {
    setEditorMode('create')
    setEditorKey('')
    setEditorValueText('{}')
    setEditorVersion(0)
    setEditorError(null)
    setEditorOpen(true)
  }

  const openEditEditor = async (key: string) => {
    setEditorLoadingKey(key)
    try {
      const entry = await storageApi.get(key)
      setEditorMode('edit')
      setEditorKey(key)
      setEditorValueText(JSON.stringify(entry.value ?? null, null, 2))
      setEditorVersion(entry.version ?? 0)
      setEditorError(null)
      setEditorOpen(true)
    } catch (error) {
      message.error(apiErrorMessage(error, '读取存储键失败'))
    } finally {
      setEditorLoadingKey(null)
    }
  }

  const handleEditorSave = async () => {
    const key = editorKey.trim()
    const keyError = validateStorageKey(key)
    if (keyError) {
      setEditorError(keyError)
      return
    }
    const parsed = parseJsonInput(editorValueText)
    if (!parsed.ok) {
      setEditorError(parsed.error)
      return
    }
    setEditorError(null)
    setEditorSaving(true)
    try {
      const outcome = await saveStorageKey(storageApi, key, parsed.value, editorVersion)
      if (outcome.status === 'saved') {
        setEditorOpen(false)
        await invalidateStorage(key)
        message.success('存储键已保存')
      } else {
        setEditorOpen(false)
        setConflict({
          kind: 'save',
          key,
          localValue: parsed.value,
          serverEntry: outcome.serverEntry,
          scope: 'generic',
        })
      }
    } catch (error) {
      setEditorError(apiErrorMessage(error, '保存存储键失败'))
    } finally {
      setEditorSaving(false)
    }
  }

  const handleResetKey = async (meta: UserStorageMeta) => {
    const key = meta.key ?? ''
    if (!key) return
    try {
      const outcome = await resetStorageKey(storageApi, key, meta.version ?? 0)
      if (outcome.status === 'deleted') {
        await invalidateStorage(key)
        message.success('存储键已重置')
      } else {
        setConflict({
          kind: 'delete',
          key,
          serverEntry: outcome.serverEntry,
          scope: 'generic',
        })
      }
    } catch (error) {
      message.error(apiErrorMessage(error, '重置存储键失败'))
    }
  }

  // ---------- 409 冲突处理 ----------
  const handleAdoptServer = async () => {
    if (!conflict) return
    if (conflict.scope === 'prefs') {
      const serverPrefs = extractUserPreferences(conflict.serverEntry.value)
      if (serverPrefs.themeMode) setThemeMode(serverPrefs.themeMode)
      if (typeof serverPrefs.sidebarCollapsed === 'boolean') {
        setSidebarCollapsed(serverPrefs.sidebarCollapsed)
      }
    }
    await invalidateStorage(conflict.key)
    setConflict(null)
    message.info('已采用服务端最新版本')
  }

  const handleRetryOverwrite = async () => {
    if (!conflict) return
    setConflictBusy(true)
    try {
      if (conflict.kind === 'save') {
        const outcome = await retrySaveWithServerVersion(
          storageApi,
          conflict.key,
          conflict.localValue,
          conflict.serverEntry,
        )
        if (outcome.status === 'saved') {
          await invalidateStorage(conflict.key)
          setConflict(null)
          message.success('已基于服务端最新版本覆盖保存')
        } else {
          setConflict({ ...conflict, serverEntry: outcome.serverEntry })
          message.warning('服务端版本再次变化，请确认最新内容后重试')
        }
      } else {
        const outcome = await resetStorageKey(
          storageApi,
          conflict.key,
          conflict.serverEntry.version ?? 0,
        )
        if (outcome.status === 'deleted') {
          await invalidateStorage(conflict.key)
          setConflict(null)
          message.success('已基于服务端最新版本重置')
        } else {
          setConflict({ ...conflict, serverEntry: outcome.serverEntry })
          message.warning('服务端版本再次变化，请确认最新内容后重试')
        }
      }
    } catch (error) {
      message.error(apiErrorMessage(error, '冲突处理失败'))
    } finally {
      setConflictBusy(false)
    }
  }

  const metaColumns: TableProps<UserStorageMeta>['columns'] = [
    {
      title: '存储键',
      dataIndex: 'key',
      key: 'key',
      render: (key: string | undefined) => (
        <Text className="mono-num" strong>
          {key}
        </Text>
      ),
    },
    {
      title: '版本',
      dataIndex: 'version',
      key: 'version',
      width: 90,
      render: (version: number | undefined) => (
        <Text className="mono-num">v{version ?? 0}</Text>
      ),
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
      width: 220,
      render: (_, record) => {
        const key = record.key ?? ''
        return (
          <Space size={4}>
            <Button
              type="text"
              size="small"
              icon={<EyeOutlined />}
              loading={editorLoadingKey === key}
              aria-label={`查看编辑 ${key}`}
              onClick={() => void openEditEditor(key)}
            >
              查看/编辑
            </Button>
            <Popconfirm
              title="确认重置该存储键？"
              description="将删除云端记录（携带 If-Match 乐观锁），本地值不受影响。"
              okText="确认重置"
              cancelText="取消"
              onConfirm={() => void handleResetKey(record)}
            >
              <Button
                type="text"
                size="small"
                danger
                icon={<DeleteOutlined />}
                aria-label={`重置 ${key}`}
              >
                重置
              </Button>
            </Popconfirm>
          </Space>
        )
      },
    },
  ]

  const conflictTitle =
    conflict?.kind === 'delete' ? '删除冲突（409）' : '保存冲突（409）'
  const conflictValueText =
    conflict && conflict.serverEntry.value !== undefined
      ? JSON.stringify(conflict.serverEntry.value, null, 2)
      : 'null'

  return (
    <Space orientation="vertical" size={16} style={{ width: '100%' }}>
      <Card
        className="console-card"
        title={
          <Space>
            <UserOutlined style={{ color: 'var(--color-accent)' }} />
            <span>个人资料</span>
          </Space>
        }
      >
        <Descriptions column={{ xs: 1, sm: 2, lg: 3 }} size="small" colon={false}>
          <Descriptions.Item label="用户名">
            <Text strong>{currentUser?.username || '—'}</Text>
          </Descriptions.Item>
          <Descriptions.Item label="显示名">
            <Text>{currentUser?.displayName || '—'}</Text>
          </Descriptions.Item>
          <Descriptions.Item label="用户 ID">
            <Text className="mono-num" style={{ fontSize: 12 }}>
              {currentUser?.userId || '—'}
            </Text>
          </Descriptions.Item>
          <Descriptions.Item label="角色">
            <Space size={4} wrap>
              {(currentUser?.roles ?? []).map((role) => (
                <Tag key={role} color={role === 'ROLE_ADMIN' ? 'blue' : 'default'}>
                  {role}
                </Tag>
              ))}
            </Space>
          </Descriptions.Item>
        </Descriptions>
        <Space wrap style={{ marginTop: 16 }}>
          <Input aria-label="界面昵称" placeholder="界面昵称" maxLength={32} allowClear
            value={prefs.nickname ?? ''} onChange={e => prefs.update({ nickname: e.target.value })} />
          <Segmented value={themeMode} options={[{ label: '浅色', value: 'light' }, { label: '深色', value: 'dark' }]}
            onChange={value => setThemeMode(value === 'dark' ? 'dark' : 'light')} />
          <Space><Switch aria-label="完成提示" checked={prefs.notifyOnFinish ?? true}
            onChange={value => prefs.update({ notifyOnFinish: value })} />任务页完成提示</Space>
        </Space>
        <div style={{ marginTop: 8 }}><Text type="secondary">偏好自动保存在本机，可在下方同步到云端。界面昵称不改变登录名。</Text></div>
      </Card>

      <Card
        className="console-card"
        title={
          <Space>
            <LockOutlined style={{ color: 'var(--color-accent)' }} />
            <span>修改登录密码</span>
          </Space>
        }
      >
        <Form<PasswordFormValues>
          form={passwordForm}
          layout="vertical"
          requiredMark="optional"
          style={{ maxWidth: 420 }}
        >
          <Form.Item
            name="oldPassword"
            label="当前密码"
            rules={[{ required: true, message: '请输入当前密码' }]}
          >
            <Input.Password autoComplete="current-password" placeholder="输入当前登录密码" />
          </Form.Item>
          <Form.Item
            name="newPassword"
            label="新密码"
            extra="8～64 位，须同时包含字母与数字；改密后当前会话保持可用，其他终端自动下线"
            rules={[
              { required: true, message: '请输入新密码' },
              { min: 8, max: 64, message: '密码长度须为 8～64 位' },
              {
                pattern: /^(?=.*[A-Za-z])(?=.*\d).+$/,
                message: '密码须同时包含字母与数字',
              },
            ]}
          >
            <Input.Password autoComplete="new-password" placeholder="输入新密码" />
          </Form.Item>
          <Form.Item
            name="confirmPassword"
            label="确认新密码"
            dependencies={['newPassword']}
            rules={[
              { required: true, message: '请再次输入新密码' },
              ({ getFieldValue }) => ({
                validator(_, value) {
                  if (!value || getFieldValue('newPassword') === value) {
                    return Promise.resolve()
                  }
                  return Promise.reject(new Error('两次输入的新密码不一致'))
                },
              }),
            ]}
          >
            <Input.Password autoComplete="new-password" placeholder="再次输入新密码" />
          </Form.Item>
          <Button
            type="primary"
            loading={changingPassword}
            onClick={() => void handlePasswordChange()}
          >
            保存新密码
          </Button>
        </Form>
      </Card>

      <NotificationEndpointsCard />

      <Card
        className="console-card"
        title={
          <Space>
            <CloudSyncOutlined style={{ color: 'var(--color-accent)' }} />
            <span>偏好云同步（user_storage 乐观锁）</span>
          </Space>
        }
        extra={
          <Button
            icon={<ReloadOutlined />}
            loading={prefsQuery.isFetching}
            onClick={() => {
              void prefsQuery.refetch()
              void metaQuery.refetch()
            }}
          >
            刷新
          </Button>
        }
      >
        <Space orientation="vertical" size={14} style={{ width: '100%' }}>
          {prefsQuery.isError && (
            <Alert
              type="error"
              showIcon
              title="读取云端偏好失败"
              description={apiErrorMessage(prefsQuery.error)}
            />
          )}

          <Descriptions column={{ xs: 1, sm: 2 }} size="small" colon={false}>
            <Descriptions.Item label="本地主题">
              <Tag color={themeMode === 'dark' ? 'blue' : 'default'}>
                {themeMode === 'dark' ? '深色' : '浅色'}
              </Tag>
            </Descriptions.Item>
            <Descriptions.Item label="本地侧边栏">
              <Tag>{sidebarCollapsed ? '收起' : '展开'}</Tag>
            </Descriptions.Item>
            <Descriptions.Item label="云端版本">
              <Text className="mono-num">{cloudEntry ? `v${cloudVersion}` : '未同步'}</Text>
            </Descriptions.Item>
            <Descriptions.Item label="云端更新时间">
              <Text className="mono-num">{formatDateTime(cloudEntry?.updatedAt)}</Text>
            </Descriptions.Item>
          </Descriptions>

          <div>
            <Text type="secondary" style={{ fontSize: 12 }}>
              云端 userPreferences 当前值：
            </Text>
            <pre
              className="mono-num"
              style={{
                margin: '6px 0 0',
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
              {cloudEntry ? JSON.stringify(cloudEntry.value ?? null, null, 2) : '云端暂无偏好记录'}
            </pre>
          </div>

          <Space wrap>
            <Button
              type="primary"
              icon={<SyncOutlined />}
              loading={syncingPrefs}
              onClick={() => void handleSyncPrefs()}
            >
              同步本地偏好到云端
            </Button>
            <Button disabled={!hasCloudPrefs} onClick={handleRestorePrefs}>
              从云端恢复本地偏好
            </Button>
            <Popconfirm
              title="确认重置云端偏好？"
              description="将携带 If-Match 删除云端 userPreferences（冲突时提示处理）。"
              okText="确认重置"
              cancelText="取消"
              disabled={!cloudEntry}
              onConfirm={() => void handleResetCloudPrefs()}
            >
              <Button danger icon={<DeleteOutlined />} disabled={!cloudEntry}>
                重置云端偏好
              </Button>
            </Popconfirm>
          </Space>
        </Space>
      </Card>

      <Card
        className="console-card"
        title="云存储键（user_storage）"
        extra={
          <Space wrap>
            <Button
              icon={<ReloadOutlined />}
              loading={metaQuery.isFetching}
              onClick={() => void metaQuery.refetch()}
            >
              刷新
            </Button>
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreateEditor}>
              新增存储键
            </Button>
          </Space>
        }
        styles={{ body: { padding: 0 } }}
      >
        {metaQuery.isError && (
          <Alert
            type="error"
            showIcon
            title="加载云存储键列表失败"
            description={apiErrorMessage(metaQuery.error)}
            style={{ margin: 16 }}
          />
        )}
        <Table<UserStorageMeta>
          rowKey={(r) => r.key ?? ''}
          columns={metaColumns}
          dataSource={metaList}
          loading={metaQuery.isPending}
          scroll={{ x: 680 }}
          pagination={metaList.length > 20 ? { pageSize: 20, showSizeChanger: false } : false}
          locale={{ emptyText: '暂无云存储键，可点击“新增存储键”或迁移旧浏览器数据' }}
        />
      </Card>

      <Modal
        title={editorMode === 'create' ? '新增存储键' : `编辑存储键：${editorKey}`}
        open={editorOpen}
        onCancel={() => setEditorOpen(false)}
        onOk={() => void handleEditorSave()}
        confirmLoading={editorSaving}
        okText="保存"
        cancelText="取消"
        width={560}
        destroyOnHidden
      >
        <Space orientation="vertical" size={12} style={{ width: '100%' }}>
          {editorError && <Alert type="error" showIcon title={editorError} />}
          <div>
            <Text strong style={{ display: 'block', marginBottom: 4 }}>
              存储键
            </Text>
            <Input
              value={editorKey}
              onChange={(e) => setEditorKey(e.target.value)}
              maxLength={128}
              disabled={editorMode === 'edit'}
              placeholder="如 batchSettings"
              className="mono-num"
            />
            <Text type="secondary" style={{ fontSize: 12 }}>
              仅字母、数字与 _ . : -，禁止包含 token/password/secret/credential 敏感子串
            </Text>
          </div>
          <div>
            <Text strong style={{ display: 'block', marginBottom: 4 }}>
              JSON 值（当前版本 v{editorVersion}）
            </Text>
            <Input.TextArea
              value={editorValueText}
              onChange={(e) => {
                setEditorValueText(e.target.value)
                setEditorError(null)
              }}
              rows={10}
              spellCheck={false}
              style={{ fontFamily: 'var(--font-mono)', fontSize: 13 }}
            />
            <Text type="secondary" style={{ fontSize: 12 }}>
              保存时携带 If-Match: {editorVersion}；若云端版本已变化将返回 409 并进入冲突处理
            </Text>
          </div>
        </Space>
      </Modal>

      <Modal
        title={conflictTitle}
        open={Boolean(conflict)}
        onCancel={() => setConflict(null)}
        width={560}
        destroyOnHidden
        footer={
          <Space>
            <Button onClick={() => setConflict(null)} disabled={conflictBusy}>
              取消
            </Button>
            <Button onClick={() => void handleAdoptServer()} disabled={conflictBusy}>
              采用服务端最新版
            </Button>
            <Button
              type="primary"
              danger
              loading={conflictBusy}
              onClick={() => void handleRetryOverwrite()}
            >
              {conflict?.kind === 'delete' ? '重试覆盖删除' : '重试覆盖保存'}
            </Button>
          </Space>
        }
      >
        <Space orientation="vertical" size={12} style={{ width: '100%' }}>
          <Alert
            type="warning"
            showIcon
            title={`存储键 ${conflict?.key ?? ''} 的云端版本已更新（服务端 v${conflict?.serverEntry.version ?? 0}）`}
            description="你的操作基于旧版本。可“采用服务端最新版”（偏好会自动应用到本地），或“重试覆盖”以服务端最新版本号作为 If-Match 再次提交。"
          />
          <div>
            <Text type="secondary" style={{ fontSize: 12 }}>
              服务端最新值（v{conflict?.serverEntry.version ?? 0}）：
            </Text>
            <pre
              className="mono-num"
              style={{
                margin: '6px 0 0',
                padding: '8px 10px',
                borderRadius: 6,
                background: 'var(--color-surface-muted)',
                border: '1px solid var(--color-border)',
                fontSize: 12,
                maxHeight: 220,
                overflow: 'auto',
                whiteSpace: 'pre-wrap',
                wordBreak: 'break-word',
                color: 'var(--color-text-secondary)',
              }}
            >
              {conflictValueText}
            </pre>
          </div>
          {conflict?.kind === 'save' && (
            <div>
              <Text type="secondary" style={{ fontSize: 12 }}>
                你准备写入的本地值：
              </Text>
              <pre
                className="mono-num"
                style={{
                  margin: '6px 0 0',
                  padding: '8px 10px',
                  borderRadius: 6,
                  background: 'var(--color-surface-muted)',
                  border: '1px solid var(--color-border)',
                  fontSize: 12,
                  maxHeight: 160,
                  overflow: 'auto',
                  whiteSpace: 'pre-wrap',
                  wordBreak: 'break-word',
                  color: 'var(--color-text-secondary)',
                }}
              >
                {JSON.stringify(conflict.localValue, null, 2)}
              </pre>
            </div>
          )}
        </Space>
      </Modal>
    </Space>
  )
}
