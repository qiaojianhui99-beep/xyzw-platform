import { CopyOutlined, EyeOutlined, SafetyOutlined } from '@ant-design/icons'
import { Alert, App, Button, Input, Modal, Space, Typography } from 'antd'
import { useState } from 'react'
import { gameTokensApi, type TokenReveal, type TokenSummary } from '../../api/gameTokens'
import { apiErrorCode, apiErrorMessage } from '../../utils/request'

const { Text } = Typography

interface TokenRevealModalProps {
  token: TokenSummary | null
  onClose: () => void
}

/**
 * 受限明文揭示弹窗：
 * - 明文仅存组件局部 state，不进 TanStack Query / Zustand / localStorage；
 * - 按 token.id 隔离并随关闭立即清空内存。
 */
export function TokenRevealModal({ token, onClose }: TokenRevealModalProps) {
  const { message } = App.useApp()
  const [revealed, setRevealed] = useState<TokenReveal | null>(null)
  const [loading, setLoading] = useState(false)
  const [errorText, setErrorText] = useState<string | null>(null)

  const currentRevealed = revealed && revealed.id === token?.id ? revealed : null

  const handleReveal = async () => {
    if (!token?.id) return
    setLoading(true)
    setErrorText(null)
    try {
      const data = await gameTokensApi.reveal(token.id)
      setRevealed(data)
    } catch (error) {
      const code = apiErrorCode(error)
      if (code === 'TOKEN_REVEAL_RATE_LIMITED') {
        setErrorText('查看明文次数已达每小时上限（10 次），请稍后再试。')
      } else {
        setErrorText(apiErrorMessage(error, '查看明文失败'))
      }
    } finally {
      setLoading(false)
    }
  }

  const handleCopy = async () => {
    if (!currentRevealed?.credential) return
    try {
      await navigator.clipboard.writeText(currentRevealed.credential)
      message.success('已复制凭据到剪贴板，请勿泄露给他人')
    } catch {
      message.error('复制失败，请手动选中复制')
    }
  }

  const handleClose = () => {
    setRevealed(null)
    setErrorText(null)
    onClose()
  }

  return (
    <Modal
      title={
        <Space>
          <SafetyOutlined style={{ color: 'var(--color-warning)' }} />
          <span>受限查看凭证明文</span>
        </Space>
      }
      open={Boolean(token)}
      onCancel={handleClose}
      width={520}
      destroyOnHidden
      footer={
        currentRevealed ? (
          <Space>
            <Button icon={<CopyOutlined />} onClick={() => void handleCopy()}>
              复制凭据
            </Button>
            <Button type="primary" onClick={handleClose}>
              关闭并清除内存
            </Button>
          </Space>
        ) : (
          <Space>
            <Button onClick={handleClose} disabled={loading}>
              取消
            </Button>
            <Button
              type="primary"
              danger
              icon={<EyeOutlined />}
              loading={loading}
              onClick={() => void handleReveal()}
            >
              确认查看（计入审计）
            </Button>
          </Space>
        )
      }
    >
      <Space direction="vertical" size={14} style={{ width: '100%' }}>
        <Alert
          type="warning"
          showIcon
          message="高敏感操作提示"
          description="查看明文凭据会强制写入系统审计日志（TOKEN_REVEAL），并受每小时 10 次独立限流保护。关闭弹窗后明文将立即从页面内存清除。"
        />

        <div>
          <Text type="secondary">目标账号：</Text>
          <Text strong>{token?.accountName}</Text>
          <Text type="secondary" className="mono-num" style={{ marginLeft: 8 }}>
            ({token?.maskedHint})
          </Text>
        </div>

        {errorText && <Alert type="error" showIcon message={errorText} />}

        {currentRevealed && (
          <Input.TextArea
            readOnly
            autoSize={{ minRows: 3, maxRows: 7 }}
            value={currentRevealed.credential}
            className="mono-num"
            style={{ fontSize: 12 }}
          />
        )}
      </Space>
    </Modal>
  )
}
