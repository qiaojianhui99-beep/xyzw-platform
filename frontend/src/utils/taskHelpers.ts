import { extraPresets } from './batchCatalog'

/** 任务模板/定时计划表单的前端校验与快捷勾选辅助（后端仍为最终校验权威）。 */

export const MAX_TEMPLATE_CONFIG_BYTES = 64 * 1024
export const MAX_CRON_LENGTH = 64
export const MAX_TARGET_TOKENS = 100

export type ParseConfigResult =
  | { ok: true; value: Record<string, unknown> }
  | { ok: false; error: string }

/** 计算序列化后配置的 UTF-8 字节数。 */
export function getTemplateConfigBytes(config: Record<string, unknown>): number {
  return new TextEncoder().encode(JSON.stringify(config)).length
}

/** 解析模板 config 文本：空文本视为 {}；必须是 JSON 对象且序列化后 ≤ 64KB（UTF-8）。 */
export function parseTemplateConfig(raw: string): ParseConfigResult {
  const text = raw.trim()
  if (!text) {
    return { ok: true, value: {} }
  }
  let parsed: unknown
  try {
    parsed = JSON.parse(text)
  } catch {
    return { ok: false, error: '配置不是合法的 JSON 文本' }
  }
  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return { ok: false, error: '配置必须是 JSON 对象（例如 {"key":"value"}）' }
  }
  const bytes = getTemplateConfigBytes(parsed as Record<string, unknown>)
  if (bytes > MAX_TEMPLATE_CONFIG_BYTES) {
    return { ok: false, error: `配置序列化后超过 64KB 上限（当前 ${bytes} 字节）` }
  }
  return { ok: true, value: parsed as Record<string, unknown> }
}

/** 校验 cron 表达式（Spring CronExpression 为 6 段：秒 分 时 日 月 周）。 */
export function validateCronExpr(cron: string): string | null {
  const text = cron.trim()
  if (!text) return '请输入 cron 表达式'
  if (text.length > MAX_CRON_LENGTH) return `cron 表达式最长 ${MAX_CRON_LENGTH} 字符`
  const fields = text.split(/\s+/)
  if (fields.length !== 6) {
    return 'cron 表达式须为 6 段：秒 分 时 日 月 周（如 0 0 12 * * *）'
  }
  const fieldPattern = /^[0-9A-Za-z*?/,\-#]+$/
  if (fields.some((field) => !fieldPattern.test(field))) {
    return 'cron 表达式包含非法字符'
  }
  return null
}

export function isUuid(value: string): boolean {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value.trim())
}

/**
 * Run 详情轮询判定：除 PENDING/RUNNING 外，取消接口会先写 Run 终态，Worker 稍后才在步骤边界
 * 把 RUNNING 步骤落为 CANCELED。只要还有活动步骤就继续轮询，避免页面停在过期的「运行中」。
 */
export function shouldPollRunDetail(
  run:
    | {
        status?: string
        steps?: ReadonlyArray<{ status?: string }>
      }
    | undefined,
): boolean {
  if (!run) return false
  if (run.status === 'PENDING' || run.status === 'RUNNING') return true
  return (run.steps ?? []).some(
    (step) => step.status === 'PENDING' || step.status === 'RUNNING',
  )
}

/** 按分组快捷勾选：把分组内 ACTIVE 的 Token 合并进已选集合，保持顺序且去重。 */
export function mergeGroupTargets(
  selected: readonly string[],
  groupTokenIds: readonly string[],
  activeTokenIds: ReadonlySet<string>,
): string[] {
  const merged = new Set(selected)
  for (const tokenId of groupTokenIds) {
    if (activeTokenIds.has(tokenId)) merged.add(tokenId)
  }
  return Array.from(merged)
}

/** 从列表中移除一组 Token（分组反选快捷操作）。 */
export function removeTargets(selected: readonly string[], tokenIds: readonly string[]): string[] {
  const removing = new Set(tokenIds)
  return selected.filter((id) => !removing.has(id))
}

export function formatConfigSummary(config: unknown): string {
  if (config === null || config === undefined) return '{}'
  try {
    return JSON.stringify(config)
  } catch {
    return '{}'
  }
}

export type GameTaskPresetCategory = 'daily' | 'single' | 'batch'

export interface GameTaskPreset {
  readonly key: string
  readonly label: string
  readonly defaultName: string
  readonly kind: string
  readonly category: GameTaskPresetCategory
  readonly description: string
  readonly config: Record<string, unknown>
}

export const DEFAULT_BLACK_MARKET_PURCHASE_LIST = [
  { itemId: 2002, discount: 10 },
  { itemId: 2003, discount: 10 },
  { itemId: 2004, discount: 10 },
  { itemId: 1012, discount: 7 },
] as const

/**
 * 对应后端 StepPlanner.PRESET_GAME_ACTIONS 与 GameActionExecutor 的全部 19 个一键模板预设。
 */
export const GAME_TASK_PRESETS: readonly GameTaskPreset[] = [
  {
    key: 'daily_routine',
    label: '每日全套日常',
    defaultName: '每日全套日常',
    kind: 'daily_routine',
    category: 'daily',
    description:
      '按服务器快照补差执行日常、竞技场、军团/每日 BOSS、积分与活跃宝箱、挂机加钟、黑市、盐罐、邮件等',
    config: {
      share: true,
      friendGold: true,
      buyGold: true,
      buyGoldTimes: 1,
      freeRecruit: true,
      claimHangUp: true,
      claimReward: true,
      fillHelpSlots: true,
      claimBottle: true,
      openBox: false,
      itemId: 2001,
      number: 10,
      blackMarket: true,
      claimCollection: true,
      clubSignIn: true,
      claimMail: true,
      arenaEnable: false,
      arenaFormation: 1,
      arenaMaxBattles: 3,
      bossTimes: 0,
      bossFormation: 1,
      dailyBossTimes: 0,
      claimDailyTaskPoints: true,
      claimDailyPointRewards: true,
      claimWeeklyPointRewards: false,
    },
  },
  {
    key: 'hang_up_claim',
    label: '挂机领奖+加钟',
    defaultName: '挂机领奖与精准加钟',
    kind: 'hang_up_claim',
    category: 'daily',
    description: '领取挂机奖励并严格按服务器剩余助力槽位精准补加钟',
    config: {
      claimReward: true,
      fillHelpSlots: true,
    },
  },
  {
    key: 'game_sign_in',
    label: '每日+俱乐部签到',
    defaultName: '每日与俱乐部签到',
    kind: 'game_sign_in',
    category: 'single',
    description: '依次执行系统每日签到与俱乐部签到（已签到自动跳过）',
    config: {},
  },
  {
    key: 'club_sign_in',
    label: '俱乐部签到',
    defaultName: '俱乐部签到',
    kind: 'club_sign_in',
    category: 'single',
    description: '单独执行俱乐部签到（legion_signin，已签或未入团自动跳过）',
    config: {},
  },
  {
    key: 'open_box',
    label: '批量开宝箱',
    defaultName: '批量开启木质宝箱',
    kind: 'open_box',
    category: 'single',
    description: 'itemId: 2001 木质 / 2002 青铜 / 2003 黄金 / 2004 铂金',
    config: {
      itemId: 2001,
      number: 10,
    },
  },
  {
    key: 'black_market',
    label: '黑市采购',
    defaultName: '一键黑市采购',
    kind: 'black_market',
    category: 'single',
    description: '按游戏内黑市采购清单执行 store_purchase',
    config: {},
  },
  {
    key: 'claim_mail',
    label: '领取邮件附件',
    defaultName: '一键领取邮件附件',
    kind: 'claim_mail',
    category: 'single',
    description: '执行 mail_claimallattachment 领取全部可领邮件',
    config: {},
  },
  {
    key: 'bottle_claim',
    label: '盐罐收罐',
    defaultName: '盐罐一键收罐',
    kind: 'bottle_claim',
    category: 'single',
    description: '依次执行盐罐助手停止、启动与领取',
    config: {},
  },
  {
    key: 'collection_free',
    label: '珍宝阁免费奖励',
    defaultName: '珍宝阁免费奖励',
    kind: 'collection_free',
    category: 'single',
    description: '领取珍宝阁每日免费奖励（已领自动跳过）',
    config: {},
  },
  {
    key: 'role_sync',
    label: '角色连通检查',
    defaultName: '角色连通性检查',
    kind: 'role_sync',
    category: 'single',
    description: '建立游戏 WSS 会话并拉取 role_getroleinfo，校验账号凭据有效性',
    config: {},
  },
  {
    key: 'climb_tower',
    label: '批量爬塔',
    defaultName: '批量爬塔挑战',
    kind: 'climb_tower',
    category: 'batch',
    description: '按服务端体力自动切阵容爬塔并领取每 10 层奖励，结束自动恢复原阵容',
    config: {
      formationId: 1,
      maxClimb: 100,
      autoClaimRewards: true,
    },
  },
  {
    key: 'climb_weird_tower',
    label: '批量怪塔/合成',
    defaultName: '批量怪塔挑战与合成',
    kind: 'climb_weird_tower',
    category: 'batch',
    description: '领免费能量、切阵容爬异界塔、补领章节与每日任务并自动两两合成，结束恢复原阵容',
    config: {
      formationId: 1,
      maxClimb: 100,
      claimFreeEnergy: true,
      mergeItems: true,
      maxMergeRounds: 20,
      autoClaimTasks: true,
    },
  },
  {
    key: 'batch_fish',
    label: '批量钓鱼',
    defaultName: '批量钓鱼与积分兑换',
    kind: 'batch_fish',
    category: 'batch',
    description: '按服务端鱼竿库存 10 连+余数拆分钓鱼，每 5 轮复查库存并可选兑换积分',
    config: {
      fishType: 1,
      count: 100,
      claimExchange: true,
    },
  },
  {
    key: 'batch_recruit',
    label: '批量招募',
    defaultName: '批量武将招募',
    kind: 'batch_recruit',
    category: 'batch',
    description: '按目标数量 10 连+余数拆分发送 hero_recruit，上限或不足自动停止',
    config: {
      recruitType: 1,
      count: 100,
    },
  },
  {
    key: 'black_market_sync',
    label: '同步黑市清单',
    defaultName: '黑市自动采购清单同步',
    kind: 'black_market_sync',
    category: 'batch',
    description: '先读服务端清单，有差异才下发 store_setpurchase 并回读校验',
    config: {
      purchaseItemList: DEFAULT_BLACK_MARKET_PURCHASE_LIST.map((item) => ({ ...item })),
    },
  },
  {
    key: 'redeem_codes',
    label: '批量兑换码',
    defaultName: '批量领取兑换码',
    kind: 'redeem_codes',
    category: 'batch',
    description: '按服务端已兑换记录去重跳过，逐码领取并脱敏输出日志',
    config: {
      codes: [],
      platformType: 'h5',
    },
  },
  {
    key: 'boss_tower',
    label: '咸王宝库',
    defaultName: '咸王宝库自动挑战',
    kind: 'boss_tower',
    category: 'batch',
    description: '按服务端当前宝库层数（1-3 挑战+开箱，4-5 仅挑战）自动执行',
    config: {
      towerRange: 'auto',
      bossCount: 2,
      boxCount: 9,
    },
  },
  {
    key: 'camp_challenge',
    label: '营地挑战',
    defaultName: '俱乐部营地挑战',
    kind: 'camp_challenge',
    category: 'batch',
    description: '按服务端当日次数上限选取未击败守卫挑战，并可选领取营地任务奖励',
    config: {
      formationId: 1,
      maxChallenges: 3,
      claimTasks: true,
    },
  },
  {
    key: 'legacy_claim',
    label: '功法残卷领取',
    defaultName: '功法残卷一键领取',
    kind: 'legacy_claim',
    category: 'batch',
    description: '执行 legacy_claimhangup 领取功法残卷挂机奖励（无可领自动跳过）',
    config: {},
  },
  ...extraPresets,
]

export function findGameTaskPreset(kind: string): GameTaskPreset | undefined {
  const normalized = kind.trim().toLowerCase()
  return GAME_TASK_PRESETS.find((preset) => preset.kind === normalized)
}
