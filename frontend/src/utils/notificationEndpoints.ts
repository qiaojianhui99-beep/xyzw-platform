export type NotificationKindValue = 'WECOM' | 'DINGTALK' | 'BARK' | 'WEBHOOK'

export interface NotificationKindOption {
  value: NotificationKindValue
  label: string
  color: string
  placeholder: string
}

export const MAX_WEBHOOK_NAME_LENGTH = 100
export const MAX_WEBHOOK_URL_LENGTH = 2048

export const NOTIFICATION_KIND_OPTIONS: readonly NotificationKindOption[] = [
  {
    value: 'WECOM',
    label: '企业微信',
    color: 'green',
    placeholder: 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=...',
  },
  {
    value: 'DINGTALK',
    label: '钉钉机器人',
    color: 'blue',
    placeholder: 'https://oapi.dingtalk.com/robot/send?access_token=...',
  },
  {
    value: 'BARK',
    label: 'Bark',
    color: 'orange',
    placeholder: 'https://api.day.app/your-device-key/',
  },
  {
    value: 'WEBHOOK',
    label: '通用 Webhook',
    color: 'purple',
    placeholder: 'https://hooks.example.com/xyzw/alerts',
  },
]

const KIND_MAP = new Map<string, NotificationKindOption>(
  NOTIFICATION_KIND_OPTIONS.map((item) => [item.value, item]),
)

export function findNotificationKind(kind?: string): NotificationKindOption | undefined {
  if (!kind) return undefined
  return KIND_MAP.get(kind.trim().toUpperCase())
}

export function formatNotificationKind(kind?: string): string {
  return findNotificationKind(kind)?.label ?? (kind || '未知')
}

/**
 * Webhook URL 前端前置校验（后端仍执行完整公网 DNS / SSRF 校验）：
 * - 新建必填，编辑留空表示保留原加密地址；
 * - 必须为合法 https:// URL（不允许内嵌 user:pass@ 凭据），长度不超过 2048。
 */
export function validateWebhookUrlInput(raw: string, required: boolean): string | null {
  const trimmed = raw.trim()
  if (!trimmed) {
    return required ? '请输入 Webhook 地址' : null
  }
  if (trimmed.length > MAX_WEBHOOK_URL_LENGTH) {
    return `Webhook 地址最长 ${MAX_WEBHOOK_URL_LENGTH} 字符`
  }
  let parsed: URL
  try {
    parsed = new URL(trimmed)
  } catch {
    return '请输入合法的 HTTPS URL'
  }
  if (parsed.protocol !== 'https:') {
    return '生产通知端点仅支持 https:// 地址'
  }
  if (!parsed.hostname) {
    return 'Webhook 地址缺少有效主机名'
  }
  if (parsed.username || parsed.password) {
    return 'Webhook 地址不得包含用户名或密码'
  }
  return null
}

export function formatEndpointTarget(targetHost?: string, targetHint?: string): string {
  const host = (targetHost ?? '').trim()
  const hint = (targetHint ?? '').trim()
  if (host && hint) return `${host} (${hint})`
  return host || hint || '已加密托管'
}
