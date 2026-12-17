import { describe, expect, it } from 'vitest'
import { formatDateTime, formatRoleNameTemplate } from './format'

describe('format utils', () => {
  it('formats role name template with variables and fallback', () => {
    expect(
      formatRoleNameTemplate('{name}-{index}-{id}({server})', {
        name: '咸鱼大侠',
        roleId: '1001',
        roleIndex: 2,
        serverName: '100服',
      }),
    ).toBe('咸鱼大侠-2-1001(100服)')

    expect(formatRoleNameTemplate('', { roleId: '99', roleIndex: 0 })).toBe('角色_99-0-99')
  })

  it('truncates generated account name to 128 characters', () => {
    const longName = '角'.repeat(200)
    expect(formatRoleNameTemplate('{name}', { name: longName }).length).toBe(128)
  })

  it('formats ISO date string or returns placeholder for empty values', () => {
    expect(formatDateTime(null)).toBe('—')
    expect(formatDateTime(undefined)).toBe('—')
    expect(formatDateTime('2026-12-17T06:05:04Z')).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/)
  })
})
