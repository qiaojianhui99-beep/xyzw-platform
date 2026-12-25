import test from 'node:test'
import assert from 'node:assert/strict'
import { importSchedules, previewSchedules } from '../lib/schedules.mjs'

const plan = {
  id: 'A', name: '周常', selectedTokens: ['a', 'b'], selectedTasks: ['batchStudy', 'resetBottles', 'batchlingguanzi'],
  runType: 'daily', runTime: '12:30', enabled: true,
}
function preview(...scheduledTasks) {
  return previewSchedules({ scheduledTasks, userStorage: [] }, 'Asia/Shanghai', Date.parse('2026-12-23T00:00:00Z'))
}

test('legacy daily time, ordering, filters and duplicate IDs', () => {
  const [daily, duplicate] = preview(plan, plan)
  assert.deepEqual(daily.next, ['2026-12-23T04:30:00.000Z', '2026-12-24T04:30:00.000Z', '2026-12-25T04:30:00.000Z'])
  assert.deepEqual(daily.steps.map(step => step.action), ['study_quiz', 'bottle_reset', 'bottle_collect'])
  assert.equal(duplicate.reason, 'duplicate_source')
  const [cron] = preview({ ...plan, runType: 'cron', cronExpression: '15 22 * * 6' })
  assert.equal(cron.cron, '0 15 22 * * 6')
  assert.equal(cron.next[0], '2026-12-26T14:15:00.000Z')
  const [split] = preview({ ...plan, selectedTasks: ['batchbaoku13', 'batchbaoku45'] })
  assert.deepEqual(split.steps.map(step => step.params.towerRange), ['1-3', '4-5'])
})

test('no partial import for purchases, ambiguous, unsupported or under-specified steps', async () => {
  for (const key of ['batchOpenBox', 'not-a-task', 'batchApplyLegion', 'store_purchase', 'batchLegacyGiftSendEnhanced']) {
    const plans = preview({ ...plan, selectedTasks: ['batchStudy', key] })
    assert.ok(plans[0].reason)
    const result = await importSchedules({ api: () => assert.fail('no write expected'), plans, cancelled: false })
    assert.equal(result.created, 0)
    assert.equal(result.entries[0].outcome, 'skipped')
  }
})

test('one ordered template and one paused schedule per source version', async () => {
  const templates = []
  const existing = []
  const api = async (method, path, options) => {
    if (method === 'GET') return { status: 200, json: { data: existing } }
    const body = options.body
    if (path.endsWith('task-templates')) {
      assert.equal(body.kind, 'batch_daily')
      assert.equal(body.config.steps.length, 3)
      return { status: 200, json: { data: { id: 't1', ...body } } }
    }
    assert.equal(body.startPaused, true)
    const saved = { ...body, id: 's1', status: 'PAUSED' }
    existing.push(saved)
    return { status: 200, json: { data: saved } }
  }
  const options = { api, plans: preview(plan), templates, targets: new Map([['a','1'],['b','2']]), cancelled: false }
  assert.equal((await importSchedules(options)).created, 1)
  assert.equal((await importSchedules(options)).entries[0].reason, 'already_exists')
  assert.equal(existing.length, 1)
})

test('retired actions block the entire imported plan', () => {
  for (const action of ['batchFootballBet', 'batchApexGuess', 'openWarGuessModal',
    'football_preview', 'apex_preview', 'war_cheer_preview']) {
    const [row] = preview({ ...plan, selectedTasks: ['batchStudy', action] });
    assert.equal(row.reason, 'retired_action');
    assert.equal(row.steps, undefined);
  }
});
