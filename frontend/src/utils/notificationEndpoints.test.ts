import { describe, expect, it } from 'vitest'
import {
  formatEndpointTarget,
  formatNotificationKind,
  MAX_WEBHOOK_URL_LENGTH,
  NOTIFICATION_KIND_OPTIONS,
  validateWebhookUrlInput,
} from './notificationEndpoints'

describe('notificationEndpoints', () => {
  it('maps all supported backend notification endpoint kinds', () => {
    expect(NOTIFICATION_KIND_OPTIONS.map((o) => o.value)).toEqual([
      'WECOM',
      'DINGTALK',
      'BARK',
      'WEBHOOK',
    ])
    expect(formatNotificationKind('WECOM')).toBe('企业微信')
    expect(formatNotificationKind('dingtalk')).toBe('钉钉机器人')
    expect(formatNotificationKind('BARK')).toBe('Bark')
    expect(formatNotificationKind('WEBHOOK')).toBe('通用 Webhook')
    expect(formatNotificationKind('CUSTOM')).toBe('CUSTOM')
  })

  it('validates https webhook URLs and rejects http/credentials/oversized inputs', () => {
    expect(validateWebhookUrlInput('https://hooks.example.com/notify/abc123', true)).toBeNull()
    expect(validateWebhookUrlInput('   ', false)).toBeNull()
    expect(validateWebhookUrlInput('   ', true)).toContain('请输入')
    expect(validateWebhookUrlInput('http://hooks.example.com/notify', true)).toContain('https://')
    expect(validateWebhookUrlInput('https://user:pass@hooks.example.com/notify', true)).toContain(
      '用户名或密码',
    )
    expect(validateWebhookUrlInput('not-a-url', true)).toContain('合法')
    expect(
      validateWebhookUrlInput(`https://hooks.example.com/${'a'.repeat(MAX_WEBHOOK_URL_LENGTH)}`, true),
    ).toContain(`${MAX_WEBHOOK_URL_LENGTH}`)
  })

  it('formats masked target host and hint cleanly', () => {
    expect(formatEndpointTarget('qyapi.weixin.qq.com', '****9f2a')).toBe(
      'qyapi.weixin.qq.com (****9f2a)',
    )
    expect(formatEndpointTarget('api.day.app', undefined)).toBe('api.day.app')
    expect(formatEndpointTarget(undefined, undefined)).toBe('已加密托管')
  })
})
