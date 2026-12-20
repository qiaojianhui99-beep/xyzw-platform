import {
  CheckCircleOutlined,
  ClockCircleOutlined,
  ExclamationCircleOutlined,
  QrcodeOutlined,
  ReloadOutlined,
  ScanOutlined,
} from '@ant-design/icons'
import { useQueryClient } from '@tanstack/react-query'
import {
  Alert,
  App,
  Button,
  Input,
  Modal,
  Space,
  Spin,
  Table,
  Tag,
  Typography,
  type TableProps,
} from 'antd'
import { useEffect, useMemo, useRef, useState } from 'react'
import {
  gameTokensApi,
  type WechatQrRole,
  type WechatQrSession,
} from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import { formatRoleNameTemplate } from '../../utils/format'
import { apiErrorMessage } from '../../utils/request'

const { Text } = Typography

interface WechatQrModalProps {
  open: boolean
  onClose: () => void
  onImported?: () => void
  /** 传入已过期 Token ID 时，同一扫码链路进入原地续期模式。 */
  targetTokenId?: string
  targetAccountName?: string
}

function roleKey(role: WechatQrRole): string {
  return `${role.roleId ?? ''}@${role.serverId ?? 0}`
}

/** 弹窗关闭即销毁并触发 unmount cleanup，避免在 effect 中同步 setState。 */
function WechatQrSessionModalContent({
  onClose,
  onImported,
  targetTokenId,
  targetAccountName,
}: {
  onClose: () => void
  onImported?: () => void
  targetTokenId?: string
  targetAccountName?: string
}) {
  const { message } = App.useApp()
  const queryClient = useQueryClient()
  const isRenewal = Boolean(targetTokenId)

  const [attempt, setAttempt] = useState(0)
  const [session, setSession] = useState<WechatQrSession | null>(null)
  const [qrImageUrl, setQrImageUrl] = useState<string | null>(null)
  const [loadingQr, setLoadingQr] = useState(true)
  const [errorText, setErrorText] = useState<string | null>(null)
  const [nameTemplate, setNameTemplate] = useState('{name}-{index}-{id}')
  const [selectedKeys, setSelectedKeys] = useState<string[]>([])
  const [confirming, setConfirming] = useState(false)

  const sessionIdRef = useRef<string | null>(null)
  const confirmedSubmittedRef = useRef(false)

  // 每次挂载或点击“刷新二维码”（attempt 递增）时创建新会话，卸载或重拉时清理未确认会话
  useEffect(() => {
    let cancelled = false
    confirmedSubmittedRef.current = false

    const init = async () => {
      try {
        const created = await gameTokensApi.createWechatQrSession()
        if (cancelled) {
          if (created.sessionId) {
            void gameTokensApi.cancelWechatQrSession(created.sessionId).catch(() => {})
          }
          return
        }
        sessionIdRef.current = created.sessionId ?? null
        setSession(created)
        setQrImageUrl(created.qrImageDataUrl ?? null)
        setErrorText(null)
      } catch (error) {
        if (!cancelled) {
          setErrorText(apiErrorMessage(error, '获取微信登录二维码失败'))
        }
      } finally {
        if (!cancelled) {
          setLoadingQr(false)
        }
      }
    }
    void init()

    return () => {
      cancelled = true
      const id = sessionIdRef.current
      sessionIdRef.current = null
      if (id && !confirmedSubmittedRef.current) {
        void gameTokensApi.cancelWechatQrSession(id).catch(() => {})
      }
    }
  }, [attempt])

  const sessionId = session?.sessionId

  // 按 sessionId 严格单飞串行长轮询（不依赖 status 避免 PENDING→SCANNED 切换产生并发请求）
  useEffect(() => {
    if (!sessionId) {
      return
    }
    let stopped = false
    let inFlight = false
    let nextTimer: number | null = null
    let activeController: AbortController | null = null

    const clearTimer = () => {
      if (nextTimer !== null) {
        window.clearTimeout(nextTimer)
        nextTimer = null
      }
    }

    const scheduleNext = (delayMs: number) => {
      if (stopped) return
      clearTimer()
      nextTimer = window.setTimeout(() => {
        nextTimer = null
        void pollOnce()
      }, delayMs)
    }

    let lastStatus: string = 'PENDING'

    const pollOnce = async () => {
      if (stopped || inFlight || document.hidden) return
      inFlight = true
      const startedAt = Date.now()
      const controller = new AbortController()
      activeController = controller
      try {
        const next = await gameTokensApi.pollWechatQrSession(sessionId, controller.signal)
        if (stopped || controller.signal.aborted) return
        setErrorText(null)
        setSession(next)
        if (next.status === 'CONFIRMED') {
          const roles = next.roles ?? []
          setSelectedKeys(isRenewal
            ? (roles.length === 1 ? [roleKey(roles[0])] : [])
            : roles.map(roleKey))
          stopped = true
          return
        }
        if (next.status === 'EXPIRED') {
          stopped = true
          return
        }
        const elapsed = Date.now() - startedAt
        const justScanned = lastStatus !== 'SCANNED' && next.status === 'SCANNED'
        lastStatus = next.status ?? lastStatus
        // 刚进入 SCANNED 或真实长轮询返回（>=400ms）时立即发起下一轮（后端会自动挂起 &last=404 长轮询）
        // 仅当接口在 <400ms 内快速空回时做 500ms 退避，防止热循环
        scheduleNext(justScanned || elapsed >= 400 ? 50 : 500)
      } catch (error) {
        if (stopped || controller.signal.aborted) return
        const axiosCode = (error as { code?: string } | null)?.code
        if (axiosCode === 'ERR_CANCELED') return
        const timedOut =
          axiosCode === 'ECONNABORTED'
          || (error instanceof Error && error.message.includes('timeout'))
        if (timedOut) {
          // 长轮询客户端超时属正常等待，静默立即续轮而不弹出红框打扰
          scheduleNext(100)
          return
        }
        setErrorText(apiErrorMessage(error, '查询扫码状态失败'))
        scheduleNext(2000)
      } finally {
        if (activeController === controller) {
          activeController = null
        }
        inFlight = false
      }
    }

    const onVisibility = () => {
      if (!document.hidden && !stopped && !inFlight) {
        clearTimer()
        void pollOnce()
      }
    }
    document.addEventListener('visibilitychange', onVisibility)
    // 二维码就绪后立即开启首次长轮询，消除起步空等
    void pollOnce()

    return () => {
      stopped = true
      clearTimer()
      activeController?.abort()
      activeController = null
      document.removeEventListener('visibilitychange', onVisibility)
    }
  }, [sessionId, isRenewal])

  const roles = useMemo(() => session?.roles ?? [], [session?.roles])

  const handleRefresh = () => {
    setLoadingQr(true)
    setErrorText(null)
    setSession(null)
    setQrImageUrl(null)
    setSelectedKeys([])
    setAttempt((n) => n + 1)
  }

  const handleConfirm = async () => {
    if (!session?.sessionId) return
    const selectedSet = new Set(selectedKeys)
    const selections = roles
      .filter((r) => selectedSet.has(roleKey(r)))
      .map((r) => ({
        roleId: r.roleId ?? '',
        serverId: r.serverId ?? 0,
        accountName: formatRoleNameTemplate(nameTemplate, r),
      }))
    if (selections.length === 0) {
      message.warning(isRenewal ? '请选择要续期的角色' : '请至少勾选一个角色')
      return
    }
    if (isRenewal && selections.length !== 1) {
      message.warning('扫码续期必须且只能选择一个角色')
      return
    }
    setConfirming(true)
    try {
      const imported = await gameTokensApi.confirmWechatQrSession(session.sessionId, {
        selections,
        ...(targetTokenId ? { targetTokenId } : {}),
      })
      confirmedSubmittedRef.current = true
      sessionIdRef.current = null
      await queryClient.invalidateQueries({ queryKey: queryKeys.tokens })
      message.success(isRenewal ? '微信扫码续期完成' : `已加密导入 ${imported.length} 个微信账号`)
      onImported?.()
      onClose()
    } catch (error) {
      message.error(apiErrorMessage(error, isRenewal ? '续期失败' : '导入角色失败'))
    } finally {
      setConfirming(false)
    }
  }

  const columns: TableProps<WechatQrRole>['columns'] = [
    {
      title: '角色名称',
      dataIndex: 'name',
      key: 'name',
      render: (name: string | undefined, record) => (
        <Space orientation="vertical" size={0}>
          <Text strong>{name || `角色_${record.roleId}`}</Text>
          <Text type="secondary" style={{ fontSize: 12 }}>
            入库名：{formatRoleNameTemplate(nameTemplate, record)}
          </Text>
        </Space>
      ),
    },
    {
      title: '区服',
      dataIndex: 'serverName',
      key: 'serverName',
      width: 100,
      render: (v: string | undefined) => <Tag>{v || '—'}</Tag>,
    },
    {
      title: '序号',
      dataIndex: 'roleIndex',
      key: 'roleIndex',
      width: 64,
      align: 'right',
      render: (v: number | undefined) => <span className="mono-num">{v ?? 0}</span>,
    },
    {
      title: '战力',
      dataIndex: 'power',
      key: 'power',
      width: 148,
      align: 'right',
      render: (v: number | undefined) => (
        <span className="mono-num" style={{ whiteSpace: 'nowrap' }}>
          {(v ?? 0).toLocaleString()}
        </span>
      ),
    },
  ]

  const isConfirmed = session?.status === 'CONFIRMED'
  const isExpired = session?.status === 'EXPIRED'
  const isScanned = session?.status === 'SCANNED'

  return (
    <Modal
      title={
        <Space>
          <QrcodeOutlined style={{ color: 'var(--color-accent)' }} />
          <span>{isRenewal ? '微信扫码续期' : '微信扫码添加游戏账号'}</span>
        </Space>
      }
      open
      onCancel={onClose}
      width={isConfirmed ? 720 : 440}
      footer={
        isConfirmed ? (
          <Space>
            <Button onClick={onClose} disabled={confirming}>
              取消
            </Button>
            <Button
              type="primary"
              loading={confirming}
              disabled={selectedKeys.length === 0}
              onClick={() => void handleConfirm()}
            >
              {isRenewal ? '确认续期' : `确认加密入库（已选 ${selectedKeys.length} 个）`}
            </Button>
          </Space>
        ) : (
          <Space>
            <Button icon={<ReloadOutlined />} onClick={handleRefresh} loading={loadingQr}>
              刷新二维码
            </Button>
            <Button onClick={onClose}>关闭</Button>
          </Space>
        )
      }
    >
      {errorText && (
        <Alert
          type="error"
          showIcon
          title={errorText}
          style={{ marginBottom: 16 }}
          action={
            <Button size="small" onClick={handleRefresh}>
              重试
            </Button>
          }
        />
      )}

      {!isConfirmed ? (
        <div
          style={{
            display: 'flex',
            flexDirection: 'column',
            alignItems: 'center',
            gap: 16,
            padding: '12px 0',
          }}
        >
          <div
            style={{
              width: 220,
              height: 220,
              borderRadius: 12,
              border: '1px solid var(--color-border)',
              background: '#ffffff',
              display: 'grid',
              placeItems: 'center',
              overflow: 'hidden',
              position: 'relative',
            }}
          >
            {loadingQr ? (
              <Spin description="获取二维码中…" />
            ) : qrImageUrl ? (
              <>
                <img
                  src={qrImageUrl}
                  alt="微信登录二维码"
                  style={{
                    width: 204,
                    height: 204,
                    objectFit: 'contain',
                    opacity: isExpired || isScanned ? 0.2 : 1,
                    transition: 'opacity 0.2s ease',
                  }}
                />
                {isScanned && (
                  <div
                    style={{
                      position: 'absolute',
                      inset: 0,
                      display: 'flex',
                      flexDirection: 'column',
                      alignItems: 'center',
                      justifyContent: 'center',
                      gap: 10,
                      padding: 16,
                      textAlign: 'center',
                      background: 'rgba(255, 255, 255, 0.72)',
                    }}
                  >
                    <Spin />
                    <Text strong style={{ color: '#1677ff', fontSize: 13 }}>
                      已扫码，等待确认并拉取角色
                    </Text>
                  </div>
                )}
                {isExpired && (
                  <Button
                    type="primary"
                    icon={<ReloadOutlined />}
                    style={{ position: 'absolute' }}
                    onClick={handleRefresh}
                  >
                    二维码已过期，点击刷新
                  </Button>
                )}
              </>
            ) : (
              <Text type="secondary">暂无二维码</Text>
            )}
          </div>

          {isExpired ? (
            <Tag icon={<ExclamationCircleOutlined />} color="error">
              二维码已过期，请刷新后重试
            </Tag>
          ) : isScanned ? (
            <Tag icon={<ScanOutlined />} color="processing">
              已扫码，手机确认后自动拉取游戏角色（约 1~3 秒）
            </Tag>
          ) : (
            <Tag icon={<ClockCircleOutlined />} color="default">
              请使用微信扫一扫登录（有效约 {session?.expiresInSeconds ?? 180} 秒）
            </Tag>
          )}

          <Text type="secondary" style={{ fontSize: 12, textAlign: 'center' }}>
            {isRenewal
              ? '扫码确认后，请选择与原 Token 绑定的同一角色，服务端仅轮换凭据并保留分组与计划绑定，凭据不落浏览器本地。'
              : '扫码确认后，服务端自动拉取该微信下的区服角色并由您勾选入库，凭据全程密文存储、不落浏览器本地。'}
          </Text>
        </div>
      ) : (
        <Space orientation="vertical" size={14} style={{ width: '100%' }}>
          <Alert
            type="success"
            showIcon
            icon={<CheckCircleOutlined />}
            title={`扫码成功${session?.nickname ? `（微信：${session.nickname}）` : ''}，共解析到 ${roles.length} 个游戏角色`}
            description={isRenewal
              ? `请选择与原 Token${targetAccountName ? `「${targetAccountName}」` : ''}绑定的同一角色，确认后仅轮换凭据并保留分组与计划绑定。`
              : '勾选需要托管的角色后点击“确认加密入库”，服务端将直接换取角色凭据并 AES-256-GCM 加密入库。'}
          />

          {!isRenewal && (
          <div>
            <Text strong style={{ display: 'block', marginBottom: 6 }}>
              账号命名模板
            </Text>
            <Input
              value={nameTemplate}
              onChange={(e) => setNameTemplate(e.target.value)}
              placeholder="{name}-{index}-{id}"
              maxLength={64}
            />
            <Text type="secondary" style={{ fontSize: 12 }}>
              可用变量：{'{name}'} 角色名、{'{index}'} 序号、{'{id}'} 角色ID、{'{server}'} 区服
            </Text>
          </div>
          )}

          <Table<WechatQrRole>
            rowKey={roleKey}
            size="small"
            columns={columns}
            dataSource={roles}
            pagination={false}
            scroll={{ y: 280 }}
            rowSelection={{
              type: isRenewal ? 'radio' : 'checkbox',
              selectedRowKeys: selectedKeys,
              onChange: (keys) => setSelectedKeys(keys.map(String)),
            }}
            locale={{ emptyText: '该微信账号下未查询到可用游戏角色' }}
          />
        </Space>
      )}
    </Modal>
  )
}

/**
 * 方案 A 微信扫码获取游戏 Token 弹窗（唯一合法 Token 获取途径）。
 * 浏览器只展示后端转码后的二维码图片与脱敏角色列表，绝不接触 wxCode、combUser 或明文凭据。
 */
export function WechatQrModal({
  open,
  onClose,
  onImported,
  targetTokenId,
  targetAccountName,
}: WechatQrModalProps) {
  if (!open) return null
  return (
    <WechatQrSessionModalContent
      onClose={onClose}
      onImported={onImported}
      targetTokenId={targetTokenId}
      targetAccountName={targetAccountName}
    />
  )
}
