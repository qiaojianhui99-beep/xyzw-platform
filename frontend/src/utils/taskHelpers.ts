/** 任务模板/定时计划表单的前端校验与快捷勾选辅助（后端仍为最终校验权威）。 */

export const MAX_TEMPLATE_CONFIG_BYTES = 64 * 1024
export const MAX_CRON_LENGTH = 64
export const MAX_TARGET_TOKENS = 100

export type ParseConfigResult =
  | { ok: true; value: Record<string, unknown> }
  | { ok: false; error: string }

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
  const serialized = JSON.stringify(parsed)
  if (new TextEncoder().encode(serialized).length > MAX_TEMPLATE_CONFIG_BYTES) {
    return { ok: false, error: '配置序列化后超过 64KB 上限' }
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

export interface GameTaskPreset {
  readonly key: string
  readonly label: string
  readonly defaultName: string
  readonly kind: string
  readonly description: string
  readonly config: Record<string, unknown>
}

/** 对应后端 StepPlanner.PRESET_GAME_ACTIONS 与 GameActionExecutor 的一键模板预设。 */
export const GAME_TASK_PRESETS: readonly GameTaskPreset[] = [
  {
    key: 'daily_routine',
    label: '每日全套日常',
    defaultName: '每日全套日常',
    kind: 'daily_routine',
    description: '角色同步、分享、好友赠金、点金、免费招募、挂机加钟、盐罐、黑市、珍宝阁、俱乐部签到与领邮件',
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
      blackMarket: true,
      claimCollection: true,
      clubSignIn: true,
      claimMail: true,
    },
  },
  {
    key: 'hang_up_claim',
    label: '挂机领奖+加钟',
    defaultName: '挂机领奖与精准加钟',
    kind: 'hang_up_claim',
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
    description: '依次执行系统每日签到与俱乐部签到（已签到自动跳过）',
    config: {},
  },
  {
    key: 'open_box',
    label: '批量开宝箱',
    defaultName: '批量开启木质宝箱',
    kind: 'open_box',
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
    description: '按游戏内黑市采购清单执行 store_purchase',
    config: {},
  },
  {
    key: 'claim_mail',
    label: '领取邮件附件',
    defaultName: '一键领取邮件附件',
    kind: 'claim_mail',
    description: '执行 mail_claimallattachment 领取全部可领邮件',
    config: {},
  },
  {
    key: 'role_sync',
    label: '角色连通检查',
    defaultName: '角色连通性检查',
    kind: 'role_sync',
    description: '建立游戏 WSS 会话并拉取 role_getroleinfo，校验账号凭据有效性',
    config: {},
  },
]

