import { describe, expect, it } from 'vitest'
import { category, manualOnly } from './batchCatalog'
import { blackMarketPurchaseInfo, checkConfig, overlappingActions, readBatchTemplate, toBatchTemplate } from './batchSelection'
import { findGameTaskPreset, GAME_TASK_PRESETS } from './taskHelpers'

describe('批量日常迁移', () => {
  it('保留七类、分离单次动作并校验资源上限', () => {
    expect(new Set(GAME_TASK_PRESETS.map(p => category(p.kind))).size).toBe(7)
    expect(checkConfig('study_quiz', { claimRewards: true })).toBe('')
    expect(checkConfig('use_torch', { itemId: 1011, quantity: 1 })).toBeTruthy()
    expect(checkConfig('arena_battle', { count: 4 })).toBeTruthy()
    expect(checkConfig('open_box_points', { targetPoints: 50001, maxBoxes: 10 })).toBeTruthy()
    expect(checkConfig('hero_upgrade', { heroId: 0 })).toBeTruthy()
    expect(checkConfig('dream_shop', { merchantId: 1, itemIndex: 7 })).toBeTruthy()
    expect(checkConfig('legacy_gift', { recipientId: 46, quantity: 1, confirmed: true })).toBeTruthy()
  })

  it('保持原始顺序、额外参数和开关，并且不携带账号信息', () => {
    const features = ['study_quiz', 'bottle_collect', 'climb_tower'].map(k => findGameTaskPreset(k)!)
    const configs = { study_quiz: { claimRewards: false, x_note: 'extra' }, bottle_collect: {}, climb_tower: { maxClimb: 2 } }
    const saved = toBatchTemplate({ features, configs })
    expect(saved.kind).toBe('batch_daily')
    expect(readBatchTemplate(saved.kind, saved.config)).toEqual({ features, configs })
    expect(readBatchTemplate('study_quiz', { claimRewards: false }).configs.study_quiz.claimRewards).toBe(false)
  })

  it('拒绝载入不能完整还原的配置', () => {
    const a = { action: 'study_quiz', params: {} }
    for (const steps of [[a, a], [a, { action: 'other' }], [{ ...a, repeat: 2 }], [{ ...a, type: 'mock' }]]) {
      expect(() => readBatchTemplate('batch_daily', { steps })).toThrow()
    }
    for (const preset of GAME_TASK_PRESETS.filter(p => manualOnly(p.kind))) {
      expect(() => readBatchTemplate(preset.kind, preset.config)).toThrow()
      expect(() => toBatchTemplate({ features: [preset], configs: {} })).toThrow()
    }
  })

  it('根据已开启子项检查重叠', () => {
    const features = ['daily_routine', 'bottle_collect', 'arena_battle'].map(k => findGameTaskPreset(k)!)
    expect(overlappingActions({ features, configs: {} })).toEqual(['盐罐'])
    expect(overlappingActions({ features, configs: { daily_routine: { arenaEnable: true, claimBottle: false } } })).toEqual(['竞技场'])
  })

  it('识别独立黑市采购和日常内嵌黑市采购并携带清单摘要', () => {
    expect(blackMarketPurchaseInfo([{ action: 'role_sync', params: {} }])).toBeNull()
    expect(blackMarketPurchaseInfo([{ action: 'daily_routine', params: { blackMarket: false } }])).toBeNull()
    expect(blackMarketPurchaseInfo([{ action: 'black_market', params: {} }])).toEqual({
      sources: ['黑市采购'],
      syncedPurchaseList: undefined,
    })
    expect(blackMarketPurchaseInfo([
      { action: 'black_market_sync', params: { purchaseList: [{ itemId: 2002, discount: 8 }] } },
      { action: 'daily_routine', params: { blackMarket: true } },
    ])).toEqual({
      sources: ['每日全套日常（已启用黑市采购）'],
      syncedPurchaseList: [{ itemId: 2002, discount: 8 }],
    })
  })
})
