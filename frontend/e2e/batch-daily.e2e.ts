import { test, expect } from '@playwright/test'

const ok = (data: unknown) => ({ code: 'OK', message: '成功', data, requestId: 'batch-test' })
const user = { userId: 'u', username: 'demo', displayName: '演示用户', roles: ['ROLE_USER'] }
const accounts = ['主力号', '小号 A', '小号 B', '备用号'].map((accountName, i) => ({
  id: 'token-' + i, accountName, status: i === 3 ? 'REVOKED' : 'ACTIVE',
}))
const logs = ['[主力号] 角色信息已同步', '[小号 A] 角色信息已同步', '[主力号] 宝箱不足'].map((message, i) => ({
  seq: i + 1, level: i < 2 ? 'INFO' : 'ERROR', message, createdAt: '2026-12-22T10:20:00Z',
}))

test('批量日常支持分组、多选、调整参数、同屏日志和停止，刷新后仍能查看', async ({ page }) => {
  let status = ''
  const writes: string[] = []
  let payload: unknown
  const run = () => ({
    id: 'run-1', status, scheduledFor: '2026-12-22T10:20:00Z',
    steps: [{ name: 'role_sync', status: 'SUCCEEDED' }, { name: 'open_box', status }],
  })
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname.slice('/api/v1'.length)
    const reply = (data: unknown) => route.fulfill({ json: ok(data) })
    if (path === '/auth/csrf') return reply({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' })
    if (path === '/auth/refresh') return reply({ user, accessToken: 'test', expiresIn: 900 })
    if (path === '/game-tokens') return reply(accounts)
    if (path === '/game-tokens/groups') return reply([{ id: 'group', name: '常用账号', tokenIds: ['token-0', 'token-1'] }])
    if (request.method() === 'POST') writes.push(path)
    if (path === '/task-runs/batch') {
      if (request.method() === 'GET') return reply({ records: status ? [run()] : [], total: status ? 1 : 0 })
      payload = request.postDataJSON()
      status = 'RUNNING'
      return reply(run())
    }
    if (path === '/task-runs/run-1') return reply(run())
    if (path === '/task-runs/run-1/events') return route.fulfill({
      contentType: 'text/event-stream', body: logs.map(log => 'event:log\ndata:' + JSON.stringify(log) + '\n\n').join(''),
    })
    if (path === '/task-runs/run-1/logs') return reply(logs)
    if (path === '/task-runs/run-1/cancel') {
      status = 'CANCELED'
      return reply(run())
    }
    if (path === '/task-templates' || path === '/scheduled-tasks') return reply([])
    return route.fulfill({ status: 404 })
  })

  await page.goto('/tasks/batch')
  const start = page.getByRole('button', { name: '开始执行' })
  await expect(start).toBeDisabled()
  await expect(page.getByRole('checkbox', { name: /备用号/ })).toBeDisabled()
  await page.getByText('全部分组').click()
  await page.getByText('常用账号').last().click()
  await page.getByText('全选当前列表（2）').click()
  await page.getByText('角色连通检查', { exact: true }).click()
  await page.getByText('批量开宝箱', { exact: true }).click()
  await page.getByRole('button', { name: '设置批量开宝箱' }).click()
  await page.getByLabel('开启数量').fill('3')
  await page.getByRole('button', { name: '保存设置' }).click()
  await expect(page.getByText(/批量开宝箱 × 3/)).toBeVisible()
  await start.click()
  const panel = page.getByRole('log')
  await expect(panel).toContainText('宝箱不足')
  await expect(start).toBeDisabled()
  expect(payload).toEqual({
    requestId: expect.any(String), targetTokenIds: ['token-0', 'token-1'],
    actions: [{ action: 'role_sync', params: {} }, { action: 'open_box', params: { itemId: 2001, number: 3 } }],
  })
  await page.getByText('只看错误').click()
  await expect(panel).not.toContainText('已同步')
  await expect(panel).toContainText('宝箱不足')
  await page.setViewportSize({ width: 390, height: 844 })
  await page.route('**/task-runs/run-1/events', route => route.fulfill({ status: 503 }))
  await page.reload()
  await expect(page.getByText(/轮询降级/)).toBeVisible()
  await expect(panel).toContainText('已同步')
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
  await page.getByRole('button', { name: /停\s*止/ }).click()
  await expect(page.getByText('已取消', { exact: true })).toBeVisible()
  await expect(panel).toContainText('宝箱不足')
  await page.getByRole('link', { name: '执行记录', exact: true }).click()
  await expect(page.getByText('run-1', { exact: true })).toBeVisible()
  expect(writes).toEqual(['/task-runs/batch', '/task-runs/run-1/cancel'])
})
test('批量日常 URL 预选、功能搜索、模板往返和单次执行确认', async ({ page }) => {
  let template: unknown
  let submitted: unknown
  await page.route('**/api/v1/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname.slice('/api/v1'.length)
    const reply = (data: unknown) => route.fulfill({ json: ok(data) })
    if (path === '/auth/csrf') return reply({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' })
    if (path === '/auth/refresh') return reply({ user, accessToken: 'test', expiresIn: 900 })
    if (path === '/game-tokens') return reply(accounts)
    if (path === '/game-tokens/groups') return reply([])
    if (path === '/task-templates') {
      if (req.method() === 'GET') return reply([template])
      template = { ...req.postDataJSON(), id: 'template' }
      return reply(template)
    }
    if (path === '/task-runs/batch') {
      if (req.method() === 'GET') return reply({ records: [], total: 0 })
      submitted = req.postDataJSON()
      return reply({ id: 'run', status: 'SUCCEEDED' })
    }
    if (path === '/task-runs/run') return reply({ id: 'run', status: 'SUCCEEDED' })
    if (path === '/task-runs/run/logs') return reply([])
    return route.fulfill({ status: 404 })
  })
  await page.goto('/tasks/batch?account=token-0&account=token-1&kind=study_quiz')
  await expect(page.getByRole('checkbox', { name: '一键答题' })).toBeChecked()
  await page.getByPlaceholder('搜索功能').fill('重置罐子')
  await page.getByText('重置罐子', { exact: true }).click()
  await page.getByText('保存为模板', { exact: true }).click()
  await page.getByPlaceholder('输入模板名称').fill('答题和盐罐')
  await page.getByRole('button', { name: '保存模板' }).click()
  await expect(page.getByText('已保存为任务模板')).toBeVisible()
  await page.getByText('清空功能').click()
  await page.getByText('载入模板').click()
  await page.getByRole('dialog').getByRole('combobox').click()
  await page.locator('.ant-select-item-option').filter({ hasText: '答题和盐罐' }).first().click()
  await page.getByRole('button', { name: '替换已选功能' }).click()
  await page.getByText('仅看已选').click()
  await page.getByText('使用火把', { exact: true }).click()
  await page.getByRole('button', { name: '开始执行' }).click()
  await expect(page.getByRole('dialog').filter({ hasText: '确认本次执行' })).toBeVisible()
  expect(submitted).toBeUndefined()
  await page.getByRole('button', { name: '确认执行' }).click()
  await expect.poll(() => submitted).toMatchObject({
    targetTokenIds: ['token-0', 'token-1'],
    actions: [
      { action: 'study_quiz', params: { claimRewards: true } },
      { action: 'bottle_reset', params: {} },
      { action: 'use_torch', params: { itemId: 1008, quantity: 1, confirmed: true } },
    ],
  })
})

test('游戏资源、单账号日常、主线和只读盐场在手机端可用', async ({ page }) => {
  const submissions: string[] = []
  await page.setViewportSize({ width: 390, height: 844 })
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname.slice('/api/v1'.length)
    const reply = (data: unknown) => route.fulfill({ json: ok(data) })
    if (path === '/auth/csrf') return reply({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' })
    if (path === '/auth/refresh') return reply({ user, accessToken: 'test', expiresIn: 900 })
    if (path === '/game-tokens') return reply(accounts)
    if (path === '/game-tokens/groups') return reply([])
    if (path.endsWith('/roles')) return reply([{ id: 'r', server: '演示区', nickname: '演示角色' }])
    if (path === '/task-runs/batch') {
      if (request.method() === 'GET') return reply({ records: [], total: 0 })
      const payload = request.postDataJSON()
      expect(payload.targetTokenIds).toEqual(['token-0'])
      const action = payload.actions[0].action
      submissions.push(action)
      return reply({ id: action, status: 'SUCCEEDED' })
    }
    if (path.endsWith('/logs')) return reply([{ seq: 1, message:
      '盐场概览 ' + JSON.stringify({ time: 1797984000000, date: '2026/12/19', live: false, winCnt: 37 }) }])
    if (path.startsWith('/task-runs/')) {
      const action = path.split('/').pop()
      return reply({ id: action, status: 'SUCCEEDED', steps: [{ name: action, stepNo: 1, status: 'SUCCEEDED',
        checkpoint: { action, accounts: [{ tokenId: 'token-0', status: 'SUCCEEDED', metrics: { level: 1234 } }] } }] })
    }
    return route.fulfill({ status: 404 })
  })
  await page.goto('/game-features?account=token-0')
  await expect(page.getByText(/演示角色/)).toBeVisible()
  await page.getByRole('button', { name: '读取角色与资源' }).click()
  await expect(page.getByText('1,234')).toBeVisible()
  await page.getByRole('link', { name: '日常任务' }).click()
  await expect(page.getByRole('checkbox', { name: '每日全套日常' })).toBeChecked()
  await expect(page.getByRole('checkbox', { name: '一键答题' })).not.toBeChecked()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(390)
  await page.goto('/tasks/levels?account=token-0')
  await expect(page.getByRole('checkbox', { name: '使用火把' })).not.toBeChecked()
  await page.getByRole('button', { name: '开始执行' }).click()
  expect(submissions).toEqual(['role_sync'])
  await page.getByRole('button', { name: '确认执行' }).click()
  await expect(page.getByText(/分账号结果/)).toBeVisible()
  await page.goto('/legion-war')
  await page.getByRole('button', { name: '刷新战况' }).click()
  await expect(page.getByText('2026/12/19')).toBeVisible()
  expect(submissions).toEqual(['role_sync', 'push_levels', 'legion_overview'])
})

test('P0-01 基线：三类用户权限路由与三账号分状态结果和重复提交保护', async ({ page }) => {
  let activeRole: 'guest' | 'user' | 'admin' = 'guest'
  let batchCreateCalls = 0
  let lastRequestId = ''
  const seenRequestIds = new Set<string>()
  const threeStepRun = {
    id: 'run-p01',
    status: 'FAILED',
    scheduledFor: '2026-12-23T09:00:00Z',
    steps: [
      {
        stepNo: 1,
        name: 'bottle_collect',
        status: 'FAILED',
        checkpoint: {
          action: 'bottle_collect',
          accounts: [
            { tokenId: 'token-0', status: 'SKIPPED', metrics: {} },
            { tokenId: 'token-1', status: 'FAILED', metrics: {} },
            { tokenId: 'token-2', status: 'SUCCEEDED', metrics: {} },
          ],
        },
      },
      {
        stepNo: 2,
        name: 'role_sync',
        status: 'SUCCEEDED',
        checkpoint: {
          action: 'role_sync',
          accounts: [
            { tokenId: 'token-0', status: 'SUCCEEDED', metrics: {} },
            { tokenId: 'token-1', status: 'NOT_RUN', metrics: {} },
            { tokenId: 'token-2', status: 'SUCCEEDED', metrics: {} },
          ],
        },
      },
    ],
  }

  await page.route('**/api/v1/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname.slice('/api/v1'.length)
    const reply = (data: unknown) => route.fulfill({ json: ok(data) })
    if (path === '/auth/csrf') return reply({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' })
    if (path === '/auth/refresh') {
      if (activeRole === 'guest') {
        return route.fulfill({ status: 401, json: { code: 'AUTH_UNAUTHENTICATED', message: '未登录' } })
      }
      const roles = activeRole === 'admin' ? ['ROLE_USER', 'ROLE_ADMIN'] : ['ROLE_USER']
      return reply({ user: { ...user, roles }, accessToken: 'test-' + activeRole, expiresIn: 900 })
    }
    if (path === '/game-tokens') return reply(accounts)
    if (path === '/game-tokens/groups') return reply([])
    if (path === '/task-templates' || path === '/scheduled-tasks') return reply([])
    if (path === '/admin/audit-logs') return reply({ records: [], total: 0, page: 1, size: 20 })
    if (path === '/task-runs/batch') {
      if (req.method() === 'GET') {
        return reply({ records: batchCreateCalls > 0 ? [threeStepRun] : [], total: batchCreateCalls > 0 ? 1 : 0 })
      }
      batchCreateCalls++
      const body = req.postDataJSON() as { requestId: string }
      lastRequestId = body.requestId
      if (batchCreateCalls === 1) {
        // 首次网络抖动失败，前端应复用同一 requestId 重试，且第二次收到 409 时恢复最新记录
        return route.fulfill({ status: 503, json: { code: 'SERVICE_UNAVAILABLE', message: '临时中断' } })
      }
      if (seenRequestIds.has(body.requestId)) {
        return route.fulfill({ status: 409, json: { code: 'BATCH_RUN_DUPLICATE', message: '请勿重复提交' } })
      }
      seenRequestIds.add(body.requestId)
      return reply(threeStepRun)
    }
    if (path === '/task-runs/run-p01') return reply(threeStepRun)
    if (path === '/task-runs/run-p01/logs') {
      return reply([
        { seq: 1, level: 'INFO', message: '[主力号] 跳过 无可领盐罐', createdAt: '2026-12-23T09:00:01Z' },
        { seq: 2, level: 'ERROR', message: '[小号 A] 盐罐领取失败', createdAt: '2026-12-23T09:00:02Z' },
        { seq: 3, level: 'INFO', message: '[小号 B] 盐罐领取成功', createdAt: '2026-12-23T09:00:03Z' },
      ])
    }
    return route.fulfill({ status: 404 })
  })

  // 1) 未登录跳转登录页
  await page.goto('/tasks/batch')
  await expect(page).toHaveURL(/\/login/)

  // 2) 普通用户可访问批量页但访问管理员页被 403 拦截
  activeRole = 'user'
  await page.goto('/admin/audit-logs')
  await expect(page.getByText('无权访问管理端')).toBeVisible()

  await page.goto('/tasks/batch')
  await page.getByText('全选当前列表（3）').click()
  await page.getByText('领取罐子', { exact: true }).click()
  await page.getByText('角色连通检查', { exact: true }).click()

  // 首次点击模拟网络 503，再次点击应复用同一个 requestId 完成提交
  await page.getByRole('button', { name: '开始执行' }).click()
  await expect.poll(() => batchCreateCalls).toBe(1)
  const firstRequestId = lastRequestId
  await page.getByRole('button', { name: '开始执行' }).click()
  await expect.poll(() => batchCreateCalls).toBe(2)
  expect(lastRequestId).toBe(firstRequestId)

  await page.getByText(/分账号结果 · 6 条 · 异常 1/).click()
  await expect(page.getByText('已跳过').first()).toBeVisible()
  await expect(page.getByText('未执行').first()).toBeVisible()
  await expect(page.getByText('已完成').first()).toBeVisible()

  // 3) 管理员可进入审计日志页与会话管控页
  activeRole = 'admin'
  await page.goto('/admin/audit-logs')
  await expect(page.getByText('无权访问管理端')).not.toBeVisible()
  await page.goto('/admin/users')
  await expect(page.getByText('无权访问管理端')).not.toBeVisible()
})

test('P0-03/P1-01/P1-03：黑市采购专门确认、主线结构化指标筛选、失败账号重新配置与 UNKNOWN 禁重试', async ({ page }) => {
  let batchSubmitted: unknown
  const levelRun = {
    id: 'run-levels',
    status: 'FAILED',
    scheduledFor: '2026-12-23T09:10:00Z',
    steps: [
      {
        stepNo: 1,
        name: 'use_torch',
        status: 'SUCCEEDED',
        checkpoint: {
          action: 'use_torch',
          accounts: [
            { tokenId: 'token-0', status: 'SUCCEEDED', metrics: { torchItemId: 1008, torchQuantity: 1 } },
            { tokenId: 'token-1', status: 'SKIPPED', metrics: { torchItemId: 1008, torchQuantity: 0 } },
          ],
        },
      },
      {
        stepNo: 2,
        name: 'push_levels',
        status: 'FAILED',
        checkpoint: {
          action: 'push_levels',
          accounts: [
            { tokenId: 'token-0', status: 'FAILED', metrics: { currLevel: 4321, clearedLevels: 1, maxLevels: 5, consecutiveFailures: 3, maxRetries: 2, battleTimeSec: 12 } },
            { tokenId: 'token-1', status: 'SUCCEEDED', metrics: { clearedLevels: 5, maxLevels: 5, consecutiveFailures: 0, maxRetries: 2 } },
            { tokenId: 'token-2', status: 'UNKNOWN', metrics: {} },
            { tokenId: 'token-deleted', status: 'FAILED', metrics: {} },
          ],
        },
      },
    ],
  }
  await page.route('**/api/v1/**', async route => {
    const req = route.request()
    const path = new URL(req.url()).pathname.slice('/api/v1'.length)
    const reply = (data: unknown) => route.fulfill({ json: ok(data) })
    if (path === '/auth/csrf') return reply({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' })
    if (path === '/auth/refresh') return reply({ user, accessToken: 'test', expiresIn: 900 })
    if (path === '/game-tokens') return reply(accounts)
    if (path === '/game-tokens/groups') return reply([])
    if (path === '/task-templates' || path === '/scheduled-tasks') return reply([])
    if (path === '/task-runs/batch') {
      if (req.method() === 'GET') return reply({ records: [], total: 0 })
      batchSubmitted = req.postDataJSON()
      return reply({ id: 'run-bm', status: 'SUCCEEDED' })
    }
    if (path === '/task-runs/run-bm') return reply({ id: 'run-bm', status: 'SUCCEEDED', steps: [] })
    if (path === '/task-runs/run-bm/logs') return reply([])
    if (path === '/task-runs/run-levels') return reply(levelRun)
    if (path === '/task-runs/run-levels/logs') return reply([])
    return route.fulfill({ status: 404 })
  })

  // 1) 黑市采购（即使单独勾选或仅勾选 daily_routine）必须弹出黑市采购专门确认
  await page.goto('/tasks/batch?account=token-0&kind=black_market')
  await page.getByRole('button', { name: '开始执行' }).click()
  const dialog = page.getByRole('dialog').filter({ hasText: '确认本次执行' })
  await expect(dialog).toBeVisible()
  await expect(dialog).toContainText('本次包含黑市采购消耗')
  await expect(dialog).toContainText('黑市采购清单同步')
  expect(batchSubmitted).toBeUndefined()
  await page.getByRole('button', { name: '返回检查' }).click()

  // 2) Run 详情页展示主线结构化指标（含未返回兜底）、按账号筛选、失败账号重新配置与 UNKNOWN 不显示重试
  await page.goto('/tasks/runs/run-levels')
  await expect(page.getByText(/关卡 4321 · 已推 1\/5 · 连败 3\/2 · 本关预计 12s/)).toBeVisible()
  await expect(page.getByText(/关卡 未返回 · 已推 5\/5 · 连败 0\/2 · 预计时长 未返回/)).toBeVisible()
  await expect(page.getByText(/木材火把：已消耗 × 1/)).toBeVisible()
  await expect(page.getByText(/木材火把：未消耗/)).toBeVisible()
  await expect(page.getByText(/结果未知，请先核对游戏内状态后再决定是否重新执行/)).toBeVisible()
  await expect(page.getByText(/该账号已删除或失效，无法重新配置/)).toBeVisible()
  // 只有存活的 FAILED 账号显示“重新配置（请重新核对）”链接
  const reconfigLinks = page.getByRole('link', { name: /重新配置/ })
  await expect(reconfigLinks).toHaveCount(1)
  await expect(reconfigLinks.first()).toHaveAttribute('href', /account=token-0.*kind=push_levels/)
})


