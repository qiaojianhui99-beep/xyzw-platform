import { describe, expect, it } from 'vitest'
import {
  formatConfigSummary,
  GAME_TASK_PRESETS,
  isUuid,
  mergeGroupTargets,
  parseTemplateConfig,
  removeTargets,
  validateCronExpr,
} from './taskHelpers'

describe('taskHelpers', () => {
  it('parses template config JSON object and treats blank as {}', () => {
    expect(parseTemplateConfig('   ')).toEqual({ ok: true, value: {} })
    expect(parseTemplateConfig('{"a":1}')).toEqual({ ok: true, value: { a: 1 } })
  })

  it('rejects invalid JSON, non-object JSON and >64KB config', () => {
    const invalid = parseTemplateConfig('{bad')
    expect(invalid.ok).toBe(false)
    if (!invalid.ok) expect(invalid.error).toContain('JSON')

    const array = parseTemplateConfig('[1,2]')
    expect(array.ok).toBe(false)
    if (!array.ok) expect(array.error).toContain('对象')

    const huge = parseTemplateConfig(JSON.stringify({ a: 'x'.repeat(64 * 1024) }))
    expect(huge.ok).toBe(false)
    if (!huge.ok) expect(huge.error).toContain('64KB')
  })

  it('validates 6-field cron expressions', () => {
    expect(validateCronExpr('0 0 12 * * *')).toBeNull()
    expect(validateCronExpr('0 30 8 ? * MON-FRI')).toBeNull()
    expect(validateCronExpr('')).toContain('请输入')
    expect(validateCronExpr('not a cron')).toContain('6 段')
    expect(validateCronExpr('0 0 12 * * * *')).toContain('6 段')
    expect(validateCronExpr('0 0 12 * * *;drop')).toContain('非法字符')
    expect(validateCronExpr(`0 0 12 * * ${'*'.repeat(70)}`)).toContain('64')
  })

  it('merges group targets with dedupe and filters inactive tokens', () => {
    const active = new Set(['t1', 't2', 't3'])
    expect(mergeGroupTargets(['t1'], ['t1', 't2', 'inactive'], active)).toEqual(['t1', 't2'])
    expect(removeTargets(['t1', 't2', 't3'], ['t1', 't3'])).toEqual(['t2'])
  })

  it('checks UUID and config summary', () => {
    expect(isUuid('00000000-0000-0000-0000-000000000001')).toBe(true)
    expect(isUuid('not-a-uuid')).toBe(false)
    expect(formatConfigSummary({ a: 1 })).toBe('{"a":1}')
    expect(formatConfigSummary(null)).toBe('{}')
  })

  it('provides valid game task presets within kind and config limits', () => {
    expect(GAME_TASK_PRESETS.length).toBeGreaterThanOrEqual(5)
    const keys = new Set<string>()
    for (const preset of GAME_TASK_PRESETS) {
      expect(keys.has(preset.key)).toBe(false)
      keys.add(preset.key)
      expect(preset.kind.length).toBeGreaterThan(0)
      expect(preset.kind.length).toBeLessThanOrEqual(32)
      const parsed = parseTemplateConfig(JSON.stringify(preset.config))
      expect(parsed.ok).toBe(true)
    }
  })
})
