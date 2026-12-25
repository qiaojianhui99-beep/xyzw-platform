import { isDeepStrictEqual } from 'node:util';
import { createHash } from 'node:crypto';

// 只转换已核实的动作。选项均按白名单构造，不把旧页面的全部设置透传给后台。
const entries = [
  ['batchStudy', 'study_quiz', '一键答题', { claimRewards: true }],
  ['claimHangUpRewards', 'hang_up_claim', '领取挂机', { claimReward: true, fillHelpSlots: false }],
  ['batchAddHangUpTime', 'hang_up_claim', '一键加钟', { claimReward: false, fillHelpSlots: true }],
  ['resetBottles', 'bottle_reset', '重置罐子'],
  ['batchlingguanzi', 'bottle_collect', '领取罐子'],
  ['batchclubsign', 'club_sign_in', '俱乐部签到'],
  ['sign_in', 'game_sign_in', '每日与俱乐部签到'],
  ['signIn', 'game_sign_in', '每日与俱乐部签到'],
  ['batcharenafight', 'arena_battle', '竞技场战斗', { count: 3 }],
  ['batchCampChallenge', 'camp_challenge', '营地守卫', { claimTasks: false }],
  ['batchCampChallengePet', 'camp_pet', '营地宠物'],
  ['batchCampClaimTasks', 'camp_claim', '领取营地奖励'],
  ['collection_claimfreereward', 'collection_free', '珍宝阁免费奖励'],
  ['batchGenieSweep', 'genie_sweep', '灯神扫荡'],
  ['batchXuanwuBlessing', 'xuanwu_blessing', '玄武免费奖励'],
  ['climbTower', 'climb_tower', '爬塔', { autoClaimRewards: true }],
  ['batchmengjing', 'dream_select', '梦境选将'],
  ['skinChallenge', 'skin_challenge', '换皮闯关'],
  ['batchClaimPeachTasks', 'peach_claim', '蟠桃园领奖'],
  ['batchbaoku13', 'boss_tower', '宝库前 3 层', { towerRange: '1-3', bossCount: 2, boxCount: 9 }],
  ['batchbaoku45', 'boss_tower', '宝库第 4、5 层', { towerRange: '4-5', bossCount: 2, boxCount: 0 }],
  ['climbWeirdTower', 'climb_weird_tower', '爬怪异塔', { claimFreeEnergy: false, mergeItems: false, autoClaimTasks: true }],
  ['batchUseItems', 'weird_use_items', '使用怪异塔道具'],
  ['batchMergeItems', 'weird_merge', '怪异塔合成', { maxMergeRounds: 20 }],
  ['batchClaimFreeEnergy', 'weird_free', '领取怪异塔免费道具'],
  ['batchOpenBox', 'open_box', '批量开箱'],
  ['batchOpenBoxByPoints', 'open_box_points', '按积分开箱'],
  ['batchClaimBoxPointReward', 'box_point_claim', '领取宝箱积分'],
  ['batchFish', 'batch_fish', '批量钓鱼', { claimExchange: false }],
  ['batchRecruit', 'batch_recruit', '批量招募', { recruitType: 1 }],
  ['batchLegacyClaim', 'legacy_claim', '功法残卷领取'],
  ['batchTopUpFish', 'month_fish', '月度钓鱼补齐'],
  ['batchTopUpArena', 'month_arena', '月度竞技场补齐'],
];
const aliases = new Map(entries.map(entry => [entry[0], entry]));
const byAction = new Map(entries.map(entry => [entry[1], entry]));
const reviewOnly = new Set([
  'startBatch', 'daily_routine', 'batchApplyLegion', 'batchRedeemCodes', 'batchLegacyGiftSendEnhanced',
  'batchBuyDreamItems', 'legion_storebuygoods', 'store_purchase', 'store_syncpurchaseconfig',
  'batchHeroUpgrade', 'batchBookUpgrade', 'batchClaimStarRewards',
  'legionStoreBuySkinCoins', 'legion_apply', 'hero_upgrade', 'book_upgrade',
  'legacy_gift', 'dream_shop', 'legion_buy_shard', 'legion_buy_skin', 'purchase', 'black_market',
  'black_market_sync', 'redeem_codes',
  'push_levels', 'use_torch', 'book_reward_claim',
]);

class Hold extends Error {}
function hold(code) { throw new Hold(code); }

function integer(value, min, max) {
  if (value === undefined || value === null || value === '') hold('missing_parameter');
  const number = typeof value === 'string' && /^\d+$/.test(value) ? Number(value) : value;
  if (!Number.isInteger(number) || number < min || number > max) hold('invalid_parameter');
  return number;
}

const retired = new Set([
  'batchFootballBet', 'batchApexGuess', 'openWarGuessModal',
  'football_preview', 'apex_preview', 'war_cheer_preview',
]);

function step(kind, settings, overrides = {}) {
  if (retired.has(kind)) hold('retired_action');
  if (reviewOnly.has(kind)) hold('requires_review');
  const entry = aliases.get(kind) ?? byAction.get(kind);
  if (!entry) hold('unsupported_action');
  const [, action, name, fixed] = entry;
  const params = { ...fixed };
  const source = { ...settings, ...overrides };
  const num = (key, legacy, min, max) =>
    integer(overrides[key] ?? source[legacy], min, max);
  if (['arena_battle', 'month_arena', 'camp_pet', 'camp_challenge'].includes(action)) {
    params.formationId = num('formationId', 'arenaFormation', 1, 6);
  }
  switch (action) {
    case 'study_quiz':
      params.claimRewards = overrides.claimRewards ?? true;
      if (typeof params.claimRewards !== 'boolean') hold('invalid_parameter');
      break;
    case 'camp_challenge':
    case 'camp_pet':
      params.maxChallenges = num('maxChallenges', 'maxChallenges', 1, 3);
      break;
    case 'arena_battle': params.count = integer(overrides.count ?? 3, 1, 3); break;
    case 'genie_sweep': params.count = num('count', 'genieSweepCount', 1, 100); break;
    case 'weird_use_items': params.count = num('count', 'weirdUseCount', 1, 100); break;
    case 'skin_challenge': params.maxStages = num('maxStages', 'maxStages', 1, 32); break;
    case 'climb_tower':
    case 'climb_weird_tower':
      params.formationId = num('formationId', 'towerFormation', 1, 6);
      params.maxClimb = num('maxClimb', action === 'climb_tower' ? 'towerMaxClimb' : 'weirdTowerMaxClimb', 1, 100);
      break;
    case 'open_box':
      params.itemId = num('itemId', 'defaultBoxType', 2001, 2004);
      params.number = num('number', 'boxCount', 1, 1000);
      break;
    case 'open_box_points':
      params.targetPoints = num('targetPoints', 'targetBoxPoints', 10, 50000);
      params.maxBoxes = num('maxBoxes', 'maxBoxes', 1, 1000);
      break;
    case 'batch_fish':
      params.count = num('count', 'fishCount', 1, 10000);
      params.fishType = num('fishType', 'defaultFishType', 1, 2);
      break;
    case 'batch_recruit': params.count = num('count', 'recruitCount', 1, 10000); break;
    case 'month_arena': params.limit = num('limit', 'monthArenaLimit', 1, 30); break;
    case 'month_fish': params.limit = num('limit', 'monthFishLimit', 1, 320); break;
    case 'boss_tower':
    case 'hang_up_claim':
      if (!aliases.has(kind)) hold('ambiguous_action');
      break;
  }
  // Do not silently drop requested limits, optional purchases or advanced commands.
  for (const [key, value] of Object.entries(overrides)) {
    if (!Object.hasOwn(params, key) || params[key] !== value) hold('unsupported_parameter');
  }
  return { type: 'game_action', name, action, params };
}

export function mapStandaloneTemplate(kind, config) {
  try {
    // 旧签到模板曾同时保存小时/重试次数，属于调度元数据。
    const options = { ...config };
    if (kind === 'signIn' || kind === 'sign_in') {
      delete options.hour;
      delete options.retry;
    }
    const result = step(kind, {}, options);
    return { kind: result.action, config: result.params };
  } catch (e) {
    if (!(e instanceof Hold)) throw e;
    return { reason: e.message };
  }
}

// Preview supports the intersection of the legacy numeric grammar and Spring Cron.
function values(field, min, max) {
  const included = new Set();
  for (const part of field.split(',')) {
    const match = /^(\*|\d+)(?:-(\d+))?(?:\/(\d+))?$/.exec(part);
    if (!match || (match[1] === '*' && match[2])) hold('invalid_cron');
    const first = match[1] === '*' ? min : Number(match[1]);
    const last = match[2] ? Number(match[2]) : match[1] === '*' || match[3] ? max : first;
    const stride = Number(match[3] ?? 1);
    if (first < min || last > max || first > last || !Number.isSafeInteger(stride) || stride < 1) hold('invalid_cron');
    for (let n = first; n <= last; n += stride) included.add(n);
  }
  return [...included].sort((a, b) => a - b);
}

function schedule(task, now, zone) {
  if (!['Asia/Shanghai', '+08:00', 'UTC', 'Z'].includes(zone)) hold('unsupported_timezone');
  if (task.timeZone && task.timeZone !== zone) hold('timezone_conflict');
  let cron = task.cronExpression || task.cronExpr || task.cron_expression || task.cron;
  if (task.runType === 'daily' || (!task.runType && task.runTime && !cron)) {
    const m = /^(\d{1,2}):(\d{2})(?::(\d{2}))?$/.exec(task.runTime);
    if (!m) hold('invalid_daily_time');
    cron = [Number(m[3] ?? 0), Number(m[2]), Number(m[1]), '*', '*', '*'].join(' ');
  } else if (task.runType && task.runType !== 'cron') hold('unsupported_schedule');
  if (typeof cron !== 'string' || !cron.trim()) hold('missing_cron');
  const parts = cron.trim().split(/\s+/);
  if (parts.length === 5) parts.unshift('0');
  if (parts.length !== 6 || parts.join(' ').length > 64) hold('invalid_cron');
  if (parts[3] === '?') parts[3] = '*';
  if (parts[5] === '?') parts[5] = '*';
  if (parts[3] !== '*' && parts[5] !== '*') hold('ambiguous_day_filter');
  const [seconds, minutes, hours, dates, months, days] =
    parts.map((field, i) => values(field, i === 3 || i === 4 ? 1 : 0, [59, 59, 23, 31, 12, 7][i]));
  const offset = zone === 'UTC' || zone === 'Z' ? 0 : 8 * 3600_000;
  const date = new Date(now + offset);
  date.setUTCHours(0, 0, 0, 0);
  const next = [];
  for (let d = 0; d < 366 * 16; d++, date.setUTCDate(date.getUTCDate() + 1)) {
    const weekday = date.getUTCDay();
    if (!dates.includes(date.getUTCDate()) || !months.includes(date.getUTCMonth() + 1)
      || !(days.includes(weekday) || (weekday === 0 && days.includes(7)))) continue;
    for (const h of hours) for (const m of minutes) for (const s of seconds) {
      const time = date.getTime() + ((h * 60 + m) * 60 + s) * 1000 - offset;
      if (time <= now) continue;
      next.push(new Date(time).toISOString());
      if (next.length === 3) return { cron: parts.join(' '), next };
    }
  }
  hold('no_next_execution');
}

function object(value) {
  if (value == null) return {};
  if (typeof value !== 'object' || Array.isArray(value)) hold('invalid_parameter');
  return value;
}

export function previewSchedules(snapshot, zone, now = Date.now()) {
  let shared = snapshot.userStorage.find(row => row.key === 'batchSettings')?.value;
  if (typeof shared === 'string') {
    try { shared = JSON.parse(shared); } catch { shared = []; }
  }
  const seen = new Set();
  return snapshot.scheduledTasks.map((raw, index) => {
    const task = raw ?? {};
    const oldId = typeof task.id === 'string' && task.id ? task.id : 'legacy-task-' + index;
    const base = { oldId, zone, wasEnabled: task.enabled === true };
    try {
      if (!task.id || typeof task.id !== 'string') hold('missing_id');
      const version = task.version ?? 1;
      if (!['number', 'string'].includes(typeof version)) hold('invalid_version');
      const id = createHash('sha256').update(JSON.stringify([oldId, version])).digest('hex').slice(0, 24);
      if (seen.has(id)) hold('duplicate_source');
      seen.add(id);
      const { cron, next } = schedule(task, now, zone);
      Object.assign(base, { cron, next });
      if (!Array.isArray(task.selectedTokens) || !task.selectedTokens.length) hold('missing_targets');
      const targets = [...new Set(task.selectedTokens.map(String))];
      if (targets.length > 100 || targets.some(t => !t.trim())) hold('invalid_targets');
      base.targetCount = targets.length;
      if (!Array.isArray(task.selectedTasks) || !task.selectedTasks.length) hold('missing_task_type');
      if (task.selectedTasks.length > 50) hold('too_many_steps');
      const settings = { ...object(shared), ...object(task.batchSettings), ...object(task.settings) };
      const steps = task.selectedTasks.map(rawAction => {
        const key = typeof rawAction === 'string' ? rawAction : rawAction?.action;
        const params = typeof rawAction === 'string' ? task.params?.[key] : rawAction?.params;
        return step(key, settings, object(params));
      });
      const label = typeof task.name === 'string' ? task.name.trim().slice(0, 70) : '';
      return { ...base, targets, steps, prefix: 'legacy-plan:' + id + ':', label: label || '旧计划' };
    } catch (e) {
      if (!(e instanceof Hold)) throw e;
      return { ...base, reason: e.message };
    }
  });
}

export async function importSchedules({ api, plans, templates, targets, cancelled }) {
  const entries = [];
  let created = 0;
  let autoCreated = 0;
  const ready = !cancelled && plans.some(plan => !plan.reason);
  const response = ready ? await api('GET', '/api/v1/scheduled-tasks') : null;
  const existing = response?.status === 200 ? response.json?.data : null;
  for (const { steps, prefix, label, targets: oldTargets, ...base } of plans) {
    const skip = reason => entries.push({ ...base, outcome: 'skipped', reason });
    const fail = (reason, newIds = []) => entries.push({ ...base, outcome: 'failed', reason, newIds });
    if (cancelled || base.reason) {
      skip(base.reason ?? 'not_confirmed');
      continue;
    }
    if (!Array.isArray(existing) || !Array.isArray(templates)) {
      fail('cannot_verify_existing');
      continue;
    }
    const candidates = templates.filter(t => t?.name?.startsWith(prefix));
    const config = { steps };
    let template = candidates[0];
    if (candidates.length > 1 || (template && (template.kind !== 'batch_daily'
        || !isDeepStrictEqual(template.config, config)))) {
      skip('template_conflict');
      continue;
    }
    const matches = template ? existing.filter(s => s.templateId === template.id) : [];
    const targetTokenIds = [...new Set(oldTargets.map(key => targets.get(key)))];
    const mapped = !targetTokenIds.some(id => !id);
    if (matches.length) {
      const same = matches.length === 1 && matches[0].cron === base.cron
        && (!mapped || isDeepStrictEqual(new Set(matches[0].targetTokenIds), new Set(targetTokenIds)));
      entries.push({ ...base, outcome: 'skipped', reason: same ? 'already_exists' : 'schedule_conflict',
        newIds: matches.map(s => s.id) });
      continue;
    }
    if (!mapped) {
      skip('unmapped_target');
      continue;
    }
    if (!template) {
      const body = { name: prefix + label, kind: 'batch_daily', config };
      const result = await api('POST', '/api/v1/task-templates', { body });
      if (result.status !== 200 || !result.json?.data?.id) {
        fail('template_unavailable');
        continue;
      }
      template = result.json.data;
      templates.push(template);
      autoCreated++;
    }
    const res = await api('POST', '/api/v1/scheduled-tasks', {
      body: { templateId: template.id, cron: base.cron, targetTokenIds, startPaused: true },
    });
    const saved = res.json?.data;
    if (res.status !== 200 || !saved?.id) {
      fail(res.json?.code ?? 'schedule_failed');
      continue;
    }
    created++;
    if (saved.status !== 'PAUSED') {
      // Older APIs may silently ignore startPaused. Stop immediately; never approve an active import.
      await api('POST', '/api/v1/scheduled-tasks/' + encodeURIComponent(saved.id) + '/pause');
      fail('pause_not_atomic', [saved.id]);
      continue;
    }
    entries.push({ ...base, outcome: 'migrated', status: saved.status, newIds: [saved.id] });
  }
  return { entries, created, autoCreated };
}
