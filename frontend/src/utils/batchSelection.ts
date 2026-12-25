import { manualOnly } from './batchCatalog'
import { findGameTaskPreset, getTemplateConfigBytes, MAX_TEMPLATE_CONFIG_BYTES, type GameTaskPreset } from './taskHelpers'
import { getTemplateFormSchema, readStringArrayField, validateConfigForForm } from './templateConfigForm'

export type Config = Record<string, unknown>
export interface Selection {
  features: GameTaskPreset[]
  configs: Record<string, Config>
}

function object(value: unknown): value is Config {
  return !!value && typeof value === 'object' && !Array.isArray(value)
}

export function checkConfig(kind: string, config: Config): string {
  const schema = getTemplateFormSchema(kind)
  if (!schema) return '不支持该功能'
  const validation = validateConfigForForm(kind, config)
  if (!validation.ok) return validation.reason
  if ('confirmed' in config || 'steps' in config) return '参数不能携带确认状态或其他步骤'
  for (const field of schema.fields) {
    const v = config[field.key] ?? field.defaultValue
    if (field.type === 'number' && (typeof v !== 'number' || !Number.isSafeInteger(v) || v < field.min || v > field.max)) {
      return '请填写' + field.label + '，范围 ' + field.min + '～' + field.max
    }
    if (field.type === 'select' && !field.options.some(o => o.value === v)) return '请重新选择' + field.label
    if (field.type === 'stringArray' && !readStringArrayField(config, field.key, []).some(v => v.trim())) return '请填写兑换码'
    if (field.type === 'purchaseList' && (!Array.isArray(v) || !v.length || v.some(item =>
      !Number.isSafeInteger(item.itemId) || item.itemId < 1 ||
      !Number.isSafeInteger(item.discount) || item.discount < 1 || item.discount > 10))) {
      return '请设置采购商品和有效折扣（1～10）'
    }
  }
  if (kind === 'dream_shop' && config.merchantId === 1 && config.itemIndex === 7) {
    return '商人 1 的商品位置范围是 0～6'
  }
  if (kind === 'hang_up_claim' && config.claimReward === false && config.fillHelpSlots === false) {
    return '请至少开启领奖或加钟'
  }
  return ''
}

export function toBatchTemplate({ features, configs }: Selection) {
  if (!features.length) throw new Error('请先选择功能')
  const steps = features.map(preset => {
    if (manualOnly(preset.kind)) throw new Error(preset.label + '只能单次执行，无法保存到模板')
    const params = configs[preset.kind] ?? preset.config
    const error = checkConfig(preset.kind, params)
    if (error) throw new Error(preset.label + ' · ' + error)
    return { type: 'game_action', name: preset.label, action: preset.kind, params }
  })
  const config = { steps }
  if (getTemplateConfigBytes(config) > MAX_TEMPLATE_CONFIG_BYTES) throw new Error('模板超过 64 KB，请减少功能或配置内容')
  return { kind: 'batch_daily', config }
}

// 只接受能完整还原的配置。重复动作和额外步骤控制参数不能在勾选器中表达。
export function readBatchTemplate(kind: string | undefined, config: unknown): Selection {
  if (!object(config)) throw new Error('模板配置无效')
  const features: GameTaskPreset[] = []
  const configs: Selection['configs'] = {}
  const steps = 'steps' in config ? config.steps : [{ action: kind, params: config }]
  if ('steps' in config && Object.keys(config).length !== 1) throw new Error('模板含其他全局参数，请在任务模板中查看')
  if (!Array.isArray(steps) || !steps.length || steps.length > 50) throw new Error('模板步骤数量无效')
  for (const [index, step] of steps.entries()) {
    if (!object(step) || (step.type !== undefined && step.type !== 'game_action') ||
      Object.keys(step).some(key => !['type', 'name', 'action', 'params'].includes(key)) ||
      typeof step.action !== 'string' || (step.params !== undefined && !object(step.params))) {
      throw new Error('步骤 ' + (index + 1) + ' 含高级配置，请在任务模板中查看')
    }
    const preset = findGameTaskPreset(step.action)
    if (!preset) throw new Error('不支持的功能 ' + step.action)
    if (manualOnly(preset.kind)) throw new Error(preset.label + '只能在页面手动选择')
    if (features.includes(preset)) throw new Error('有重复功能 ' + preset.label + '，请在任务模板中查看')
    const params = step.params ?? {}
    if (['weird_use_items', 'open_box_points', 'month_arena', 'month_fish'].includes(preset.kind)
      && Object.keys(preset.config).some(key => !(key in params))) {
      throw new Error(preset.label + ' 缺少必要参数，请先在任务模板中补全')
    }
    const error = checkConfig(preset.kind, params)
    if (error) throw new Error(preset.label + ' · ' + error)
    features.push(preset)
    configs[preset.kind] = params
  }
  return { features, configs }
}

export function overlappingActions({ features, configs }: Selection) {
  const selected = new Map(features.map(p => [p.kind, { ...p.config, ...configs[p.kind] }]))
  const daily = selected.get('daily_routine')
  const tower = selected.get('climb_weird_tower')
  const overlaps: string[] = []
  function check(label: string, ...flags: unknown[]) {
    if (flags.filter(Boolean).length > 1) overlaps.push(label)
  }
  check('挂机', daily?.claimHangUp, selected.has('hang_up_claim'))
  check('盐罐', daily?.claimBottle, selected.has('bottle_claim'), selected.has('bottle_reset') || selected.has('bottle_collect'))
  check('黑市采购', daily?.blackMarket, selected.has('black_market'))
  check('开箱', daily?.openBox, selected.has('open_box'), selected.has('open_box_points'))
  check('钓鱼', selected.has('month_fish'), selected.has('batch_fish'))
  check('竞技场', daily?.arenaEnable, selected.has('month_arena'), selected.has('arena_battle'))
  check('俱乐部签到', daily?.clubSignIn, selected.has('club_sign_in'), selected.has('game_sign_in'))
  check('邮件', daily?.claimMail, selected.has('claim_mail'))
  check('珍宝阁', daily?.claimCollection, selected.has('collection_free'))
  check('营地领奖', selected.get('camp_challenge')?.claimTasks, selected.has('camp_claim'))
  check('怪异塔领奖', tower?.claimFreeEnergy, selected.has('weird_free'))
  check('怪异塔合成', tower?.mergeItems, selected.has('weird_merge'))
  return overlaps
}

export interface BlackMarketConfirmInfo {
  readonly sources: readonly string[]
  readonly syncedPurchaseList?: readonly { itemId: number; discount: number }[]
}

/** 识别本次批量执行中会触发实际黑市采购（store_purchase）的动作，用于强制弹出专门的采购清单与消耗确认。 */
export function blackMarketPurchaseInfo(
  actions: readonly { action: string; params: Config }[],
): BlackMarketConfirmInfo | null {
  const sources: string[] = []
  let syncedPurchaseList: { itemId: number; discount: number }[] | undefined
  for (const item of actions) {
    if (item.action === 'black_market_sync' && Array.isArray(item.params.purchaseList)) {
      syncedPurchaseList = item.params.purchaseList
        .filter((entry): entry is { itemId: number; discount: number } =>
          !!entry && typeof entry === 'object'
          && typeof (entry as { itemId?: unknown }).itemId === 'number'
          && typeof (entry as { discount?: unknown }).discount === 'number')
        .map(entry => ({ itemId: entry.itemId, discount: entry.discount }))
    }
    if (item.action === 'black_market') {
      sources.push('黑市采购')
    } else if (item.action === 'daily_routine' && item.params.blackMarket !== false) {
      sources.push('每日全套日常（已启用黑市采购）')
    }
  }
  if (!sources.length) return null
  return { sources, syncedPurchaseList }
}

