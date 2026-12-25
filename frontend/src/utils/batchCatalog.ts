import type { GameTaskPreset } from './taskHelpers'
import type { TemplateFieldDef, TemplateFormSchema } from './templateConfigForm'

export const categories = [
  { key: 'all', label: '全部' },
  { key: 'daily', label: '日常' },
  { key: 'dungeon', label: '副本' },
  { key: 'treasure', label: '宝库' },
  { key: 'weird', label: '怪异塔' },
  { key: 'resource', label: '资源' },
  { key: 'legacy', label: '功法' },
  { key: 'monthly', label: '月度' },
] as const

type Category = Exclude<(typeof categories)[number]['key'], 'all'>

const existingCategories: Record<string, Category> = {
  climb_tower: 'dungeon', boss_tower: 'treasure', climb_weird_tower: 'weird',
  batch_fish: 'resource', batch_recruit: 'resource', open_box: 'resource',
  redeem_codes: 'resource', legacy_claim: 'legacy',
}

function number(key: string, label: string, defaultValue: number, min: number, max: number): TemplateFieldDef {
  return { key, label, type: 'number', defaultValue, min, max }
}

const formation: TemplateFieldDef = {
  key: 'formationId', label: '出战阵容', type: 'select', valueType: 'number', defaultValue: 1,
  options: Array.from({ length: 6 }, (_, i) => ({ label: '阵容 ' + (i + 1), value: i + 1 })),
}
const hero = number('heroId', '目标英雄 ID', 0, 1, 2147483647)
const price = number('maxUnitPrice', '确认单价（盐锭，需与当前价格一致）', 0, 1, 1000000)

interface Action extends TemplateFormSchema {
  group: Category
  description: string
  manual: boolean
}

function action(
  group: Category, kind: string, title: string, description: string,
  fields: TemplateFieldDef[] = [], manual = false,
): Action {
  return { group, kind, title, description, fields, manual }
}

// 新增动作的选项、默认值与表单定义共用一份清单。确认状态只在发起单次执行时构造。
const actions: Action[] = [
  action('daily', 'study_quiz', '一键答题', '按账号答题，题目无法识别时不猜答案。', [
    { key: 'claimRewards', label: '答题后领取奖励', type: 'boolean', defaultValue: true },
  ]),
  action('daily', 'bottle_reset', '重置罐子', '只重新计时，不领取奖励。'),
  action('daily', 'bottle_collect', '领取罐子', '只领取盐罐奖励，不重置计时。'),
  action('daily', 'arena_battle', '竞技场战斗', '按票数和场次上限挑战，结束后恢复阵容。', [
    number('count', '最多战斗场次', 3, 1, 3), formation,
  ]),
  action('daily', 'camp_claim', '领取营地任务奖励', '只领奖，不挑战或换阵。'),
  action('daily', 'legion_apply', '申请俱乐部', '填写目标俱乐部 ID，确认后申请加入，不自动退会。', [
    number('legionId', '俱乐部 ID', 0, 1, Number.MAX_SAFE_INTEGER),
  ], true),
  action('daily', 'camp_pet', '营地挑战宠物', '按剩余次数及上限挑战宠物。', [
    formation, number('maxChallenges', '最多挑战次数', 1, 1, 3),
  ]),
  action('daily', 'genie_sweep', '灯神扫荡', '按可扫荡关卡与剩余次数执行。', [
    number('count', '最多扫荡次数', 1, 1, 100),
  ]),
  action('daily', 'xuanwu_blessing', '玄武赐福', '仅使用免费次数。'),
  action('dungeon', 'dream_select', '梦境选将', '根据梦境活动进度处理选将，不附带商品购买。'),
  action('dungeon', 'skin_challenge', '换皮闯关', '遇到失败或达到关卡上限时停止。', [
    number('maxStages', '最多挑战关数', 8, 1, 32),
  ]),
  action('dungeon', 'peach_claim', '领取蟠桃园任务', '只领取已达成的蟠桃园任务奖励。'),
  action('dungeon', 'dream_shop', '梦境商品', '金币上限为 0 或价格不明时只预览。填写上限并确认后才会尝试购买。', [
    number('merchantId', '商人编号', 1, 1, 3), number('itemIndex', '商品位置（从 0 起）', 0, 0, 7),
    number('maxPrice', '每个账号金币上限（0 为预览）', 0, 0, 100000000),
  ], true),
  action('dungeon', 'use_torch', '使用火把', '确认后按指定数量使用火把。', [
    { key: 'itemId', label: '火把类型', type: 'select', valueType: 'number', defaultValue: 1008,
      options: [{ label: '木材火把', value: 1008 }, { label: '青铜火把', value: 1009 }, { label: '咸神火把', value: 1010 }] },
    number('quantity', '使用数量', 1, 1, 999),
  ], true),
  action('dungeon', 'push_levels', '主线推关', '按关数和重试上限推进主线，不使用火把。', [
    number('maxLevels', '最多推进关数', 10, 1, 100), number('maxRetries', '最多重试次数', 2, 0, 10),
  ], true),
  action('weird', 'weird_use_items', '使用怪异塔道具', '仅使用道具，不合成。', [
    number('count', '最多使用次数', 1, 1, 100),
  ]),
  action('weird', 'weird_merge', '怪异塔合成', '只合成，不战斗。', [
    number('maxMergeRounds', '最多合成轮数', 20, 1, 20),
  ]),
  action('weird', 'weird_free', '领取怪异塔免费道具', '只领免费道具，不战斗或合成。'),
  action('resource', 'open_box_points', '按积分开箱', '按目标新增积分精确开箱，保留 200 木箱，不能凑齐则跳过。', [
    number('targetPoints', '目标新增积分', 10, 10, 50000), number('maxBoxes', '最多开启箱数', 10, 1, 1000),
  ]),
  action('resource', 'box_point_claim', '领取宝箱积分', '只领取已达成的宝箱积分奖励。'),
  action('resource', 'hero_upgrade', '英雄升星', '按指定英雄 ID 最多升一级，会消耗材料。', [hero], true),
  action('resource', 'book_upgrade', '图鉴升星', '按指定英雄 ID 最多提升图鉴一级，会消耗材料。', [hero], true),
  action('resource', 'book_reward_claim', '领取图鉴奖励', '仅领取已达成的图鉴奖励。'),
  action('resource', 'legion_buy_shard', '购买四圣碎片', '在俱乐部商店购买一次，单价、余额或商品不明时不购买。', [
    price, number('count', '购买次数', 1, 1, 1),
  ], true),
  action('resource', 'legion_buy_skin', '购买俱乐部皮肤币', '在俱乐部商店购买，单价、余额或商品不明时不购买。', [
    price, number('count', '购买次数', 1, 1, 5),
  ], true),
  action('legacy', 'legacy_gift', '赠送功法残卷', '请先在游戏内完成二次校验，无需在此输入密码。所有选中账号向同一角色赠送，送出后无法撤回。', [
    number('recipientId', '受赠角色 ID', 0, 1, Number.MAX_SAFE_INTEGER),
    number('quantity', '每个账号赠送数量', 1, 1, 9999),
  ], true),
  action('monthly', 'month_fish', '钓鱼补齐', '按月度差额钓鱼，最多消耗设定次数。', [
    number('limit', '本次钓鱼上限', 10, 1, 320),
  ]),
  action('monthly', 'month_arena', '竞技场补齐', '按月度进度和票数补齐竞技场场次。', [
    number('limit', '本次挑战上限', 3, 1, 30), formation,
  ]),
]

export const extraActions = new Map(actions.map(a => [a.kind, a]))

export const extraPresets: GameTaskPreset[] = actions.map(a => ({
  key: a.kind, kind: a.kind, label: a.title, defaultName: a.title, description: a.description,
  category: a.group === 'daily' ? 'daily' : 'batch',
  config: Object.fromEntries(a.fields.map(f => [f.key, f.defaultValue])),
}))

export function category(kind: string): Category {
  return extraActions.get(kind)?.group ?? existingCategories[kind] ?? 'daily'
}

export function manualOnly(kind: string) {
  return extraActions.get(kind.trim().toLowerCase())?.manual ?? false
}
