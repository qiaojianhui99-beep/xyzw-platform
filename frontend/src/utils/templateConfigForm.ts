/**
 * Phase 7 P7-2C：任务模板表单 Schema 与高级 JSON 双向同步纯函数。
 * - 表单只读写已知键，合并回对象时保留用户扩展键（如 x_note）；
 * - 检测到 config.steps 非空数组或已知字段类型不匹配时，保留高级 JSON 模式且不丢弃字段。
 */

import { extraActions } from './batchCatalog'
import { DEFAULT_BLACK_MARKET_PURCHASE_LIST } from './taskHelpers'

export interface SelectOption<T extends string | number = string | number> {
  readonly label: string
  readonly value: T
}

export interface PurchaseItemEntry {
  itemId: number
  discount: number
}

export type TemplateFieldDef =
  | {
      readonly key: string
      readonly label: string
      readonly type: 'boolean'
      readonly defaultValue: boolean
      readonly group?: string
      readonly description?: string
    }
  | {
      readonly key: string
      readonly label: string
      readonly type: 'number'
      readonly defaultValue: number
      readonly min: number
      readonly max: number
      readonly step?: number
      readonly group?: string
      readonly description?: string
    }
  | {
      readonly key: string
      readonly label: string
      readonly type: 'select'
      readonly valueType: 'number' | 'string'
      readonly defaultValue: number | string
      readonly options: readonly SelectOption[]
      readonly group?: string
      readonly description?: string
    }
  | {
      readonly key: string
      readonly label: string
      readonly type: 'stringArray'
      readonly defaultValue: readonly string[]
      readonly placeholder?: string
      readonly group?: string
      readonly description?: string
    }
  | {
      readonly key: string
      readonly label: string
      readonly type: 'purchaseList'
      readonly defaultValue: readonly PurchaseItemEntry[]
      readonly group?: string
      readonly description?: string
    }

export interface TemplateFormSchema {
  readonly kind: string
  readonly title: string
  readonly fields: readonly TemplateFieldDef[]
}

export const FORMATION_OPTIONS: readonly SelectOption<number>[] = [
  { label: '阵容 1', value: 1 },
  { label: '阵容 2', value: 2 },
  { label: '阵容 3', value: 3 },
  { label: '阵容 4', value: 4 },
  { label: '阵容 5', value: 5 },
  { label: '阵容 6', value: 6 },
]

export const BOX_ITEM_OPTIONS: readonly SelectOption<number>[] = [
  { label: '木质宝箱 (2001)', value: 2001 },
  { label: '青铜宝箱 (2002)', value: 2002 },
  { label: '黄金宝箱 (2003)', value: 2003 },
  { label: '铂金宝箱 (2004)', value: 2004 },
]

export const FISH_TYPE_OPTIONS: readonly SelectOption<number>[] = [
  { label: '普通鱼竿 (1 / 物品 1011)', value: 1 },
  { label: '黄金鱼竿 (2 / 物品 1012)', value: 2 },
]

export const RECRUIT_TYPE_OPTIONS: readonly SelectOption<number>[] = [
  { label: '常规付费招募 (1)', value: 1 },
]

export const TOWER_RANGE_OPTIONS: readonly SelectOption<string>[] = [
  { label: '自动识别 (auto)', value: 'auto' },
  { label: '仅 1-3 层（BOSS + 开箱）', value: '1-3' },
  { label: '仅 4-5 层（仅打 BOSS）', value: '4-5' },
]

export const PLATFORM_TYPE_OPTIONS: readonly SelectOption<string>[] = [
  { label: 'H5 / 微信小游戏 (h5)', value: 'h5' },
  { label: '微信 (wx)', value: 'wx' },
  { label: 'QQ (qq)', value: 'qq' },
]

/** 常见黑市商品目录（用户也可自由输入任意正整数 itemId）。 */
export const BLACK_MARKET_ITEM_CATALOG: readonly SelectOption<number>[] = [
  { label: '木质宝箱 (2001)', value: 2001 },
  { label: '青铜宝箱 (2002)', value: 2002 },
  { label: '黄金宝箱 (2003)', value: 2003 },
  { label: '铂金宝箱 (2004)', value: 2004 },
  { label: '普通鱼竿 (1011)', value: 1011 },
  { label: '黄金鱼竿 (1012)', value: 1012 },
  { label: '招募令 (1005)', value: 1005 },
  { label: '进阶石 (1004)', value: 1004 },
  { label: '精铁 (1003)', value: 1003 },
]

const SCHEMAS: Record<string, TemplateFormSchema> = {
  daily_routine: {
    kind: 'daily_routine',
    title: '每日全套日常配置',
    fields: [
      { key: 'share', label: '每日分享', type: 'boolean', defaultValue: true, group: '基础日常' },
      { key: 'friendGold', label: '好友赠金', type: 'boolean', defaultValue: true, group: '基础日常' },
      { key: 'buyGold', label: '每日点金', type: 'boolean', defaultValue: true, group: '基础日常' },
      {
        key: 'buyGoldTimes',
        label: '点金次数',
        type: 'number',
        defaultValue: 1,
        min: 1,
        max: 5,
        group: '基础日常',
      },
      { key: 'freeRecruit', label: '免费招募', type: 'boolean', defaultValue: true, group: '基础日常' },
      { key: 'claimHangUp', label: '挂机流程', type: 'boolean', defaultValue: true, group: '挂机与资源' },
      { key: 'claimReward', label: '领取挂机奖励', type: 'boolean', defaultValue: true, group: '挂机与资源' },
      { key: 'fillHelpSlots', label: '精准助力加钟', type: 'boolean', defaultValue: true, group: '挂机与资源' },
      { key: 'claimBottle', label: '盐罐收罐', type: 'boolean', defaultValue: true, group: '挂机与资源' },
      { key: 'blackMarket', label: '黑市采购', type: 'boolean', defaultValue: true, group: '挂机与资源' },
      { key: 'claimCollection', label: '珍宝阁免费奖励', type: 'boolean', defaultValue: true, group: '挂机与资源' },
      { key: 'clubSignIn', label: '俱乐部签到', type: 'boolean', defaultValue: true, group: '挂机与资源' },
      { key: 'claimMail', label: '领取邮件附件', type: 'boolean', defaultValue: true, group: '挂机与资源' },
      { key: 'openBox', label: '顺带开宝箱', type: 'boolean', defaultValue: false, group: '开箱选项' },
      {
        key: 'itemId',
        label: '宝箱类型',
        type: 'select',
        valueType: 'number',
        defaultValue: 2001,
        options: BOX_ITEM_OPTIONS,
        group: '开箱选项',
      },
      {
        key: 'number',
        label: '开启数量',
        type: 'number',
        defaultValue: 10,
        min: 1,
        max: 1000,
        group: '开箱选项',
      },
      {
        key: 'arenaEnable',
        label: '启用竞技场',
        type: 'boolean',
        defaultValue: false,
        group: '竞技场与 BOSS',
        description: '严格按服务端时钟 UTC+8 [06:00, 22:00) 执行',
      },
      {
        key: 'arenaFormation',
        label: '竞技场阵容',
        type: 'select',
        valueType: 'number',
        defaultValue: 1,
        options: FORMATION_OPTIONS,
        group: '竞技场与 BOSS',
      },
      {
        key: 'arenaMaxBattles',
        label: '竞技场最大场次',
        type: 'number',
        defaultValue: 3,
        min: 0,
        max: 3,
        group: '竞技场与 BOSS',
      },
      {
        key: 'bossTimes',
        label: '军团 BOSS 目标次数',
        type: 'number',
        defaultValue: 0,
        min: 0,
        max: 4,
        group: '竞技场与 BOSS',
        description: '当天希望达到的总次数（按服务端快照补差）',
      },
      {
        key: 'bossFormation',
        label: 'BOSS 阵容',
        type: 'select',
        valueType: 'number',
        defaultValue: 1,
        options: FORMATION_OPTIONS,
        group: '竞技场与 BOSS',
      },
      {
        key: 'dailyBossTimes',
        label: '每日 BOSS 次数',
        type: 'number',
        defaultValue: 0,
        min: 0,
        max: 3,
        group: '竞技场与 BOSS',
      },
      {
        key: 'claimDailyTaskPoints',
        label: '领取日常任务积分',
        type: 'boolean',
        defaultValue: true,
        group: '积分与宝箱',
      },
      {
        key: 'claimDailyPointRewards',
        label: '领取日常活跃宝箱',
        type: 'boolean',
        defaultValue: true,
        group: '积分与宝箱',
      },
      {
        key: 'claimWeeklyPointRewards',
        label: '领取周常活跃宝箱',
        type: 'boolean',
        defaultValue: false,
        group: '积分与宝箱',
      },
    ],
  },
  hang_up_claim: {
    kind: 'hang_up_claim',
    title: '挂机领奖与加钟配置',
    fields: [
      { key: 'claimReward', label: '领取挂机奖励', type: 'boolean', defaultValue: true },
      { key: 'fillHelpSlots', label: '按服务端槽位精准加钟', type: 'boolean', defaultValue: true },
    ],
  },
  open_box: {
    kind: 'open_box',
    title: '批量开宝箱配置',
    fields: [
      {
        key: 'itemId',
        label: '宝箱类型',
        type: 'select',
        valueType: 'number',
        defaultValue: 2001,
        options: BOX_ITEM_OPTIONS,
      },
      {
        key: 'number',
        label: '开启数量',
        type: 'number',
        defaultValue: 10,
        min: 1,
        max: 1000,
      },
    ],
  },
  climb_tower: {
    kind: 'climb_tower',
    title: '批量爬塔配置',
    fields: [
      {
        key: 'formationId',
        label: '爬塔阵容',
        type: 'select',
        valueType: 'number',
        defaultValue: 1,
        options: FORMATION_OPTIONS,
      },
      { key: 'maxClimb', label: '单次最大爬塔次数', type: 'number', defaultValue: 100, min: 1, max: 100 },
      { key: 'autoClaimRewards', label: '自动领取每 10 层奖励', type: 'boolean', defaultValue: true },
    ],
  },
  climb_weird_tower: {
    kind: 'climb_weird_tower',
    title: '批量怪塔配置',
    fields: [
      {
        key: 'formationId',
        label: '怪塔阵容',
        type: 'select',
        valueType: 'number',
        defaultValue: 1,
        options: FORMATION_OPTIONS,
      },
      { key: 'maxClimb', label: '单次最大挑战次数', type: 'number', defaultValue: 100, min: 1, max: 100 },
      { key: 'claimFreeEnergy', label: '有免费能量时自动领取', type: 'boolean', defaultValue: true },
      { key: 'autoClaimTasks', label: '自动领取每日任务奖励', type: 'boolean', defaultValue: true },
      { key: 'mergeItems', label: '结束后自动两两合成', type: 'boolean', defaultValue: true },
      { key: 'maxMergeRounds', label: '最大合成轮数', type: 'number', defaultValue: 20, min: 1, max: 20 },
    ],
  },
  batch_fish: {
    kind: 'batch_fish',
    title: '批量钓鱼配置',
    fields: [
      {
        key: 'fishType',
        label: '鱼竿类型',
        type: 'select',
        valueType: 'number',
        defaultValue: 1,
        options: FISH_TYPE_OPTIONS,
      },
      { key: 'count', label: '目标钓鱼次数', type: 'number', defaultValue: 100, min: 1, max: 10000 },
      { key: 'claimExchange', label: '结束后兑换钓鱼积分', type: 'boolean', defaultValue: true },
    ],
  },
  batch_recruit: {
    kind: 'batch_recruit',
    title: '批量招募配置',
    fields: [
      {
        key: 'recruitType',
        label: '招募类型',
        type: 'select',
        valueType: 'number',
        defaultValue: 1,
        options: RECRUIT_TYPE_OPTIONS,
      },
      { key: 'count', label: '目标招募次数', type: 'number', defaultValue: 100, min: 1, max: 10000 },
    ],
  },
  black_market_sync: {
    kind: 'black_market_sync',
    title: '黑市自动采购清单配置',
    fields: [
      {
        key: 'purchaseItemList',
        label: '黑市采购清单（itemId + 折扣 1~10）',
        type: 'purchaseList',
        defaultValue: DEFAULT_BLACK_MARKET_PURCHASE_LIST.map((item) => ({ ...item })),
        description: '下发前会先读 store_getpurchase，有差异才写入并回读校验',
      },
    ],
  },
  redeem_codes: {
    kind: 'redeem_codes',
    title: '批量兑换码配置',
    fields: [
      {
        key: 'codes',
        label: '兑换码列表',
        type: 'stringArray',
        defaultValue: [],
        placeholder: '每行一个兑换码，也支持逗号/分号/空格分隔',
        description: '会自动去重并跳过服务端已兑换记录，日志输出自动脱敏',
      },
      {
        key: 'platformType',
        label: '平台标识',
        type: 'select',
        valueType: 'string',
        defaultValue: 'h5',
        options: PLATFORM_TYPE_OPTIONS,
      },
    ],
  },
  boss_tower: {
    kind: 'boss_tower',
    title: '咸王宝库配置',
    fields: [
      {
        key: 'towerRange',
        label: '允许层数范围',
        type: 'select',
        valueType: 'string',
        defaultValue: 'auto',
        options: TOWER_RANGE_OPTIONS,
      },
      { key: 'bossCount', label: 'BOSS 挑战次数上限', type: 'number', defaultValue: 2, min: 1, max: 2 },
      { key: 'boxCount', label: '开箱次数上限（仅 1-3 层）', type: 'number', defaultValue: 9, min: 0, max: 9 },
    ],
  },
  camp_challenge: {
    kind: 'camp_challenge',
    title: '营地挑战配置',
    fields: [
      {
        key: 'formationId',
        label: '出战阵容',
        type: 'select',
        valueType: 'number',
        defaultValue: 1,
        options: FORMATION_OPTIONS,
      },
      { key: 'maxChallenges', label: '单次最大挑战次数', type: 'number', defaultValue: 3, min: 1, max: 3 },
      { key: 'claimTasks', label: '挑战后领取营地任务', type: 'boolean', defaultValue: true },
    ],
  },
  game_sign_in: { kind: 'game_sign_in', title: '每日与俱乐部签到', fields: [] },
  club_sign_in: { kind: 'club_sign_in', title: '俱乐部签到', fields: [] },
  black_market: { kind: 'black_market', title: '黑市采购', fields: [] },
  claim_mail: { kind: 'claim_mail', title: '领取邮件附件', fields: [] },
  bottle_claim: { kind: 'bottle_claim', title: '盐罐收罐', fields: [] },
  collection_free: { kind: 'collection_free', title: '珍宝阁免费奖励', fields: [] },
  role_sync: { kind: 'role_sync', title: '角色连通检查', fields: [] },
  legacy_claim: { kind: 'legacy_claim', title: '功法残卷领取', fields: [] },
}

export function getTemplateFormSchema(kind: string): TemplateFormSchema | null {
  const normalized = kind.trim().toLowerCase()
  return Object.hasOwn(SCHEMAS, normalized) ? SCHEMAS[normalized] : extraActions.get(normalized) ?? null
}

/** 是否包含非空 steps 高级步骤编排。 */
export function hasAdvancedSteps(config: Record<string, unknown>): boolean {
  return Array.isArray(config.steps) && config.steps.length > 0
}

function isFiniteInt(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value)
}

function isValidPurchaseList(value: unknown): value is PurchaseItemEntry[] {
  if (!Array.isArray(value)) return false
  return value.every(
    (item) =>
      item !== null &&
      typeof item === 'object' &&
      !Array.isArray(item) &&
      isFiniteInt((item as Record<string, unknown>).itemId) &&
      isFiniteInt((item as Record<string, unknown>).discount),
  )
}

function isValidStringArrayOrString(value: unknown): boolean {
  if (typeof value === 'string') return true
  return Array.isArray(value) && value.every((item) => typeof item === 'string')
}

export type FormCompatibilityResult =
  | { ok: true }
  | { ok: false; code: 'NO_SCHEMA' | 'ADVANCED_STEPS' | 'TYPE_MISMATCH'; reason: string; mismatchedKeys: string[] }

/**
 * 检查当前 config 对象能否安全切到表单视图：
 * - 无对应 Schema → NO_SCHEMA
 * - 含非空 steps → ADVANCED_STEPS（提示留在高级 JSON，不覆盖 steps）
 * - 已知字段类型不匹配 → TYPE_MISMATCH（保留高级 JSON，不丢弃字段）
 */
export function validateConfigForForm(
  kind: string,
  config: Record<string, unknown>,
): FormCompatibilityResult {
  if (hasAdvancedSteps(config)) {
    return {
      ok: false,
      code: 'ADVANCED_STEPS',
      reason: '检测到高级步骤编排（config.steps），请留在高级 JSON 中编辑，避免表单覆盖步骤编排',
      mismatchedKeys: ['steps'],
    }
  }
  const schema = getTemplateFormSchema(kind)
  if (!schema) {
    return {
      ok: false,
      code: 'NO_SCHEMA',
      reason: '当前任务类型无内置表单模板，请使用高级 JSON 编辑',
      mismatchedKeys: [],
    }
  }

  const mismatchedKeys: string[] = []
  for (const field of schema.fields) {
    if (!(field.key in config) || config[field.key] === undefined) {
      continue
    }
    const raw = config[field.key]
    let valid = true
    switch (field.type) {
      case 'boolean':
        valid = typeof raw === 'boolean'
        break
      case 'number':
        valid = isFiniteInt(raw)
        break
      case 'select':
        valid =
          field.valueType === 'number'
            ? isFiniteInt(raw)
            : typeof raw === 'string'
        break
      case 'stringArray':
        valid = isValidStringArrayOrString(raw)
        break
      case 'purchaseList':
        valid = isValidPurchaseList(raw)
        break
    }
    if (!valid) {
      mismatchedKeys.push(field.key)
    }
  }

  if (mismatchedKeys.length > 0) {
    return {
      ok: false,
      code: 'TYPE_MISMATCH',
      reason: `以下字段类型与表单不匹配，无法切换表单视图（已保留原值）：${mismatchedKeys.join('、')}`,
      mismatchedKeys,
    }
  }
  return { ok: true }
}

/**
 * 把单个表单字段合并回原 config 对象，保留所有未知扩展键（如 x_note）。
 */
export function mergeFormFieldIntoConfig(
  baseConfig: Record<string, unknown>,
  key: string,
  value: unknown,
): Record<string, unknown> {
  return {
    ...baseConfig,
    [key]: value,
  }
}

/**
 * 把多个表单字段合并回原 config 对象，保留所有未知扩展键。
 */
export function mergeFormValuesIntoConfig(
  baseConfig: Record<string, unknown>,
  updates: Record<string, unknown>,
): Record<string, unknown> {
  return {
    ...baseConfig,
    ...updates,
  }
}

/** 规范化兑换码输入文本（按空白、换行、逗号、中文逗号、分号拆分并去重保序）。 */
export function normalizeRedeemCodesInput(raw: string): string[] {
  const seen = new Set<string>()
  const result: string[] = []
  for (const token of raw.split(/[\s,，;；]+/)) {
    const trimmed = token.trim()
    if (trimmed && !seen.has(trimmed)) {
      seen.add(trimmed)
      result.push(trimmed)
    }
  }
  return result
}

/** 读取配置中的字符串数组字段（兼容逗号/换行字符串）。 */
export function readStringArrayField(
  config: Record<string, unknown>,
  key: string,
  fallback: readonly string[],
): string[] {
  const raw = config[key]
  if (Array.isArray(raw)) {
    return raw.filter((item): item is string => typeof item === 'string')
  }
  if (typeof raw === 'string') {
    return normalizeRedeemCodesInput(raw)
  }
  return [...fallback]
}

/** 读取配置中的黑市采购清单字段。 */
export function readPurchaseListField(
  config: Record<string, unknown>,
  key: string,
  fallback: readonly PurchaseItemEntry[],
): PurchaseItemEntry[] {
  const raw = config[key]
  if (isValidPurchaseList(raw)) {
    return raw.map((item) => ({ itemId: item.itemId, discount: item.discount }))
  }
  return fallback.map((item) => ({ ...item }))
}
