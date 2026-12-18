import { describe, expect, it } from 'vitest'
import { GAME_TASK_PRESETS } from './taskHelpers'
import {
  getTemplateFormSchema,
  hasAdvancedSteps,
  mergeFormFieldIntoConfig,
  mergeFormValuesIntoConfig,
  normalizeRedeemCodesInput,
  readPurchaseListField,
  readStringArrayField,
  validateConfigForForm,
} from './templateConfigForm'

describe('templateConfigForm', () => {
  it('provides form schemas for all 19 game presets and validates default configs', () => {
    for (const preset of GAME_TASK_PRESETS) {
      const schema = getTemplateFormSchema(preset.kind)
      expect(schema).not.toBeNull()
      expect(validateConfigForForm(preset.kind, preset.config)).toEqual({ ok: true })
    }
    expect(getTemplateFormSchema('custom_unknown_kind')).toBeNull()
  })

  it('merges form fields without dropping unknown extension keys', () => {
    const base = {
      arenaEnable: true,
      arenaFormation: 1,
      itemId: 2001,
      number: 10,
      openBox: false,
      x_note: 'keep-me',
    }
    const step1 = mergeFormFieldIntoConfig(base, 'arenaFormation', 2)
    const step2 = mergeFormValuesIntoConfig(step1, {
      openBox: true,
      itemId: 2003,
      number: 25,
    })

    expect(step2).toEqual({
      arenaEnable: true,
      arenaFormation: 2,
      itemId: 2003,
      number: 25,
      openBox: true,
      x_note: 'keep-me',
    })
    // 原始对象不可变
    expect(base.arenaFormation).toBe(1)
    expect(validateConfigForForm('daily_routine', step2)).toEqual({ ok: true })
  })

  it('uses canonical itemId/number keys for both open_box and daily_routine', () => {
    const openBoxSchema = getTemplateFormSchema('open_box')
    expect(openBoxSchema?.fields.map((f) => f.key)).toEqual(['itemId', 'number'])

    const dailySchema = getTemplateFormSchema('daily_routine')
    const dailyKeys = new Set(dailySchema?.fields.map((f) => f.key))
    expect(dailyKeys.has('itemId')).toBe(true)
    expect(dailyKeys.has('number')).toBe(true)
    expect(dailyKeys.has('openBox')).toBe(true)
  })

  it('blocks switching to form mode when steps array is present or known field types mismatch', () => {
    const withSteps = { steps: [{ type: 'game_action', action: 'role_sync' }] }
    expect(hasAdvancedSteps(withSteps)).toBe(true)
    const stepsCheck = validateConfigForForm('daily_routine', withSteps)
    expect(stepsCheck.ok).toBe(false)
    if (!stepsCheck.ok) {
      expect(stepsCheck.code).toBe('ADVANCED_STEPS')
    }

    const mismatched = { arenaEnable: 'yes', arenaFormation: 'two', x_note: 'keep' }
    const typeCheck = validateConfigForForm('daily_routine', mismatched)
    expect(typeCheck.ok).toBe(false)
    if (!typeCheck.ok) {
      expect(typeCheck.code).toBe('TYPE_MISMATCH')
      expect(typeCheck.mismatchedKeys).toEqual(['arenaEnable', 'arenaFormation'])
    }

    const badPurchaseList = { purchaseItemList: [{ itemId: '2002', discount: 10 }] }
    const purchaseCheck = validateConfigForForm('black_market_sync', badPurchaseList)
    expect(purchaseCheck.ok).toBe(false)
    if (!purchaseCheck.ok) {
      expect(purchaseCheck.mismatchedKeys).toEqual(['purchaseItemList'])
    }
  })

  it('normalizes redeem codes and reads stringArray/purchaseList safely', () => {
    expect(normalizeRedeemCodesInput(' CODE-1, CODE-2，CODE-1；\nCODE-3  CODE-2 ')).toEqual([
      'CODE-1',
      'CODE-2',
      'CODE-3',
    ])
    expect(readStringArrayField({ codes: 'A,B\nA' }, 'codes', [])).toEqual(['A', 'B'])
    expect(readStringArrayField({ codes: ['X', 'Y'] }, 'codes', [])).toEqual(['X', 'Y'])
    expect(
      readPurchaseListField(
        { purchaseItemList: [{ itemId: 1012, discount: 7 }] },
        'purchaseItemList',
        [],
      ),
    ).toEqual([{ itemId: 1012, discount: 7 }])
  })
})
