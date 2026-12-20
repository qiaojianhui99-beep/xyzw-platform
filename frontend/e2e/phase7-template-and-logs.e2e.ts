import { expect, test, type BrowserContext } from '@playwright/test'

const USER = {
  userId: '00000000-0000-0000-0000-000000000001',
  username: 'admin',
  displayName: '管理员',
  roles: ['ROLE_ADMIN', 'ROLE_USER'],
}

const ok = (data: unknown) => ({ code: 'OK', message: '成功', data, requestId: 'e2e-p7' })
const NOW = '2026-12-18T12:00:00Z'
const RUN_ID = 'eeeeeeee-0000-0000-0000-000000000777'
const TASK_ID = 'dddddddd-0000-0000-0000-000000000777'
const STEPS_TPL_ID = 'aaaaaaaa-0000-0000-0000-000000000778'

async function installAuthMock(context: BrowserContext) {
  await context.route('**/api/v1/auth/csrf', (route) =>
    route.fulfill({ json: ok({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' }) }),
  )
  await context.route('**/api/v1/auth/refresh', (route) =>
    route.fulfill({ json: ok({ accessToken: 'e2e-p7-access-token', expiresIn: 900, user: USER }) }),
  )
}

test('Phase 7 P7-2C：模板表单与高级 JSON 双向同步（保留未知键、steps 提示）及 Run SSE 日志多维筛选', async ({
  context,
}) => {
  await installAuthMock(context)

  const templates: Array<{
    id: string
    name: string
    kind: string
    config: Record<string, unknown>
    createdAt: string
    updatedAt: string
  }> = [
    {
      id: STEPS_TPL_ID,
      name: '高级多步编排',
      kind: 'daily_routine',
      config: {
        steps: [{ name: '同步角色', type: 'game_action', action: 'role_sync', params: {} }],
      },
      createdAt: NOW,
      updatedAt: NOW,
    },
  ]
  const createdTemplates: Array<{ name: string; kind: string; config: Record<string, unknown> }> = []

  await context.route(/\/api\/v1\/task-templates(\?.*)?$/, async (route) => {
    const method = route.request().method()
    if (method === 'GET') {
      await route.fulfill({ json: ok(templates) })
      return
    }
    if (method === 'POST') {
      const body = route.request().postDataJSON() as {
        name: string
        kind: string
        config: Record<string, unknown>
      }
      createdTemplates.push(body)
      const created = {
        id: 'aaaaaaaa-0000-0000-0000-000000000799',
        ...body,
        createdAt: NOW,
        updatedAt: NOW,
      }
      templates.push(created)
      await route.fulfill({ json: ok(created) })
      return
    }
    await route.continue()
  })

  // Mock Run 详情与 SSE 实时流（包含多账号 + INFO/WARN/ERROR 日志）
  let sseSubscribeCount = 0
  const sseLogs = [
    { id: 1, seq: 1, level: 'INFO', message: '[主力号] role_sync 成功 Lv.4000', createdAt: NOW },
    { id: 2, seq: 2, level: 'WARN', message: '[小号B] 竞技场未到开放时间窗', createdAt: NOW },
    { id: 3, seq: 3, level: 'ERROR', message: '[主力号] 凭据失效 (200760)', createdAt: NOW },
    { id: 4, seq: 4, level: 'ERROR', message: '[小号B] 写后响应超时，标记 UNKNOWN', createdAt: NOW },
  ]

  await context.route(`**/api/v1/task-runs/${RUN_ID}`, async (route) => {
    await route.fulfill({
      json: ok({
        id: RUN_ID,
        taskId: TASK_ID,
        scheduledFor: NOW,
        status: 'SUCCEEDED',
        workerId: 'worker-1',
        leaseOwner: 'worker-1',
        leaseUntil: NOW,
        startedAt: NOW,
        finishedAt: NOW,
        steps: [
          {
            id: 'step-1',
            stepNo: 1,
            name: 'daily_routine',
            status: 'SUCCEEDED',
            checkpoint: { accounts: 2 },
            updatedAt: NOW,
          },
        ],
      }),
    })
  })

  await context.route(`**/api/v1/task-runs/${RUN_ID}/events*`, async (route) => {
    sseSubscribeCount += 1
    // 保持连接打开以便页面稳定展示“实时 SSE”
    const body =
      ':stream-open\n\n' +
      sseLogs.map((log) => `event:log\nid:${log.seq}\ndata:${JSON.stringify(log)}\n\n`).join('')
    await route.fulfill({
      status: 200,
      headers: {
        'content-type': 'text/event-stream; charset=utf-8',
        'cache-control': 'no-cache',
      },
      body,
    })
  })

  const page = await context.newPage()

  // 1. 验证 steps 高级模式编辑时提示并留在高级 JSON
  await page.goto('/tasks/templates')
  await expect(page.getByText('高级多步编排', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '编辑 高级多步编排' }).click()
  const dialog = page.locator('.ant-modal')
  await expect(dialog.getByText(/检测到高级步骤编排/)).toBeVisible()
  await expect(dialog.locator('textarea')).toBeVisible()
  await dialog.getByRole('button', { name: /取\s*消/ }).click()

  // 2. 新建模板：点击每日全套日常预设 → 表单编辑 → 切高级 JSON 加未知键 → 切回表单保留 → 保存
  await page.getByRole('button', { name: '新建模板' }).click()
  await dialog.getByRole('button', { name: '每日全套日常' }).click()
  await expect(dialog.getByTestId('template-config-form')).toBeVisible()

  // 打开“顺带开宝箱”开关，修改开启数量为 25
  const openBoxSwitch = dialog.getByRole('switch', { name: '顺带开宝箱' })
  await openBoxSwitch.click()
  const numberInput = dialog.getByRole('spinbutton', { name: '开启数量' })
  await numberInput.fill('25')

  // 切换竞技场阵容为阵容 2
  const arenaFormationSelect = dialog.getByRole('combobox', { name: '竞技场阵容' })
  await arenaFormationSelect.click()
  await page.locator('.ant-select-item-option').filter({ hasText: '阵容 2' }).first().click()

  // 切换至高级 JSON，核对表单改动已写回并注入未知扩展键 x_note
  await dialog.getByText('高级 JSON', { exact: true }).click()
  const jsonArea = dialog.locator('textarea')
  const jsonBefore = JSON.parse(await jsonArea.inputValue()) as Record<string, unknown>
  expect(jsonBefore.openBox).toBe(true)
  expect(jsonBefore.number).toBe(25)
  expect(jsonBefore.arenaFormation).toBe(2)

  jsonBefore.x_note = 'keep-me'
  await jsonArea.fill(JSON.stringify(jsonBefore, null, 2))

  // 切回表单视图再改一次“启用竞技场”，确认未知键不被丢弃
  await dialog.getByText('表单视图', { exact: true }).click()
  await expect(dialog.getByTestId('template-config-form')).toBeVisible()
  await dialog.getByRole('switch', { name: '启用竞技场' }).click()

  await dialog.getByRole('button', { name: /保\s*存/ }).click()
  await expect(page.getByText('任务模板已创建')).toBeVisible()
  expect(createdTemplates).toHaveLength(1)
  expect(createdTemplates[0].kind).toBe('daily_routine')
  expect(createdTemplates[0].config).toMatchObject({
    arenaEnable: true,
    arenaFormation: 2,
    openBox: true,
    itemId: 2001,
    number: 25,
    x_note: 'keep-me',
  })

  // 3. Run 详情页：Mock SSE 日志多维筛选（级别/关键词/账号/清空筛选），不重连 SSE
  await page.goto(`/tasks/runs/${RUN_ID}`)
  await expect(page.getByTestId('run-log-count')).toContainText('显示 4 / 共 4 条')
  await expect(page.getByText('[主力号] role_sync 成功 Lv.4000')).toBeVisible()
  const sseCountAfterLoad = sseSubscribeCount
  expect(sseCountAfterLoad).toBeGreaterThanOrEqual(1)

  // 取消勾选 INFO 和 WARN，仅保留 ERROR
  const filters = page.getByTestId('run-log-filters')
  await filters.getByLabel('INFO').uncheck()
  await filters.getByLabel('WARN').uncheck()
  await expect(page.getByTestId('run-log-count')).toContainText('显示 2 / 共 4 条')
  await expect(page.getByText('[主力号] 凭据失效 (200760)')).toBeVisible()
  await expect(page.getByText('[小号B] 写后响应超时，标记 UNKNOWN')).toBeVisible()
  await expect(page.getByText('[主力号] role_sync 成功 Lv.4000')).not.toBeVisible()

  // 叠加账号筛选（验证从 [账号名] 自动提取的下拉选项）与关键词“unknown”
  const accountCombo = filters.getByRole('combobox', { name: '按账号筛选日志' })
  await accountCombo.click()
  await expect(page.locator('.ant-select-item-option').filter({ hasText: '主力号' }).first()).toBeVisible()
  await page.locator('.ant-select-item-option').filter({ hasText: '小号B' }).first().click()
  await filters.getByPlaceholder('搜索日志关键词').fill('unknown')
  await expect(page.getByTestId('run-log-count')).toContainText('显示 1 / 共 4 条')
  await expect(page.getByText('[小号B] 写后响应超时，标记 UNKNOWN')).toBeVisible()
  await expect(page.getByText('[主力号] 凭据失效 (200760)')).not.toBeVisible()

  // 无匹配时显示空态
  await filters.getByPlaceholder('搜索日志关键词').fill('not-exists-keyword')
  await expect(page.getByText('当前筛选条件下无匹配日志')).toBeVisible()

  // 清空筛选恢复全部 4 条日志
  await filters.getByRole('button', { name: '清空筛选' }).click()
  await expect(page.getByTestId('run-log-count')).toContainText('显示 4 / 共 4 条')
  await expect(page.getByText('[主力号] role_sync 成功 Lv.4000')).toBeVisible()
})
