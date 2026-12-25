import { describe, expect, it } from 'vitest'
import {
  findGameTaskPreset,
  formatConfigSummary,
  GAME_TASK_PRESETS,
  getTemplateConfigBytes,
  isUuid,
  MAX_TEMPLATE_CONFIG_BYTES,
  mergeGroupTargets,
  parseTemplateConfig,
  removeTargets,
  shouldPollRunDetail,
  validateCronExpr,
} from './taskHelpers'

const EXPECTED_BACKEND_PRESET_KINDS = [
  'daily_routine',
  'hang_up_claim',
  'game_sign_in',
  'role_sync',
  'open_box',
  'black_market',
  'claim_mail',
  'club_sign_in',
  'bottle_claim',
  'collection_free',
  'climb_tower',
  'climb_weird_tower',
  'batch_fish',
  'batch_recruit',
  'black_market_sync',
  'redeem_codes',
  'boss_tower',
  'camp_challenge',
  'legacy_claim',
  'study_quiz',
  'bottle_reset',
  'bottle_collect',
  'arena_battle',
  'camp_claim',
  'legion_apply',
  'camp_pet',
  'genie_sweep',
  'xuanwu_blessing',
  'dream_select',
  'skin_challenge',
  'peach_claim',
  'dream_shop',
  'use_torch',
  'push_levels',
  'weird_use_items',
  'weird_merge',
  'weird_free',
  'open_box_points',
  'box_point_claim',
  'hero_upgrade',
  'book_upgrade',
  'book_reward_claim',
  'legion_buy_shard',
  'legion_buy_skin',
  'legacy_gift',
  'month_fish',
  'month_arena',
] as const

describe('taskHelpers', () => {
  it('parses template config JSON object and treats blank as {}', () => {
    expect(parseTemplateConfig('   ')).toEqual({ ok: true, value: {} })
    expect(parseTemplateConfig('{"a":1}')).toEqual({ ok: true, value: { a: 1 } })
  })

  it('rejects invalid JSON, non-object JSON and >64KB config (exact UTF-8 boundary)', () => {
    const invalid = parseTemplateConfig('{bad')
    expect(invalid.ok).toBe(false)
    if (!invalid.ok) expect(invalid.error).toContain('JSON')

    const array = parseTemplateConfig('[1,2]')
    expect(array.ok).toBe(false)
    if (!array.ok) expect(array.error).toContain('对象')

    // 刚好 65536 字节合法，65537 字节拒绝
    const overhead = getTemplateConfigBytes({ a: '' })
    const exactOk = parseTemplateConfig(
      JSON.stringify({ a: 'x'.repeat(MAX_TEMPLATE_CONFIG_BYTES - overhead) }),
    )
    expect(exactOk.ok).toBe(true)

    const oneByteOver = parseTemplateConfig(
      JSON.stringify({ a: 'x'.repeat(MAX_TEMPLATE_CONFIG_BYTES - overhead + 1) }),
    )
    expect(oneByteOver.ok).toBe(false)
    if (!oneByteOver.ok) expect(oneByteOver.error).toContain('64KB')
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

  it('keeps polling run detail while the run or any step is still active', () => {
    expect(shouldPollRunDetail(undefined)).toBe(false)
    expect(shouldPollRunDetail({ status: 'PENDING', steps: [] })).toBe(true)
    expect(shouldPollRunDetail({ status: 'RUNNING', steps: [] })).toBe(true)
    // 取消接口先返回终态，Worker 尚未在步骤边界收尾：必须继续轮询直至步骤终态。
    expect(shouldPollRunDetail({ status: 'CANCELED', steps: [{ status: 'RUNNING' }] })).toBe(true)
    expect(shouldPollRunDetail({ status: 'CANCELED', steps: [{ status: 'PENDING' }] })).toBe(true)
    expect(
      shouldPollRunDetail({
        status: 'CANCELED',
        steps: [{ status: 'SUCCEEDED' }, { status: 'CANCELED' }],
      }),
    ).toBe(false)
    expect(shouldPollRunDetail({ status: 'SUCCEEDED', steps: [{ status: 'SUCCEEDED' }] })).toBe(false)
  })

  it('covers all backend PRESET_GAME_ACTIONS within kind and config limits', () => {
    expect(GAME_TASK_PRESETS).toHaveLength(EXPECTED_BACKEND_PRESET_KINDS.length)
    const keys = new Set<string>()
    const kinds = new Set<string>()
    for (const preset of GAME_TASK_PRESETS) {
      expect(keys.has(preset.key)).toBe(false)
      keys.add(preset.key)
      kinds.add(preset.kind)
      expect(preset.kind.length).toBeGreaterThan(0)
      expect(preset.kind.length).toBeLessThanOrEqual(32)
      const parsed = parseTemplateConfig(JSON.stringify(preset.config))
      expect(parsed.ok).toBe(true)
    }
    for (const expectedKind of EXPECTED_BACKEND_PRESET_KINDS) {
      expect(kinds.has(expectedKind)).toBe(true)
      expect(findGameTaskPreset(expectedKind)).toBeDefined()
    }
  })
})
