import { expect, test, type BrowserContext } from '@playwright/test'

const USER = {
  userId: '00000000-0000-0000-0000-000000000001',
  username: 'admin',
  displayName: '管理员',
  roles: ['ROLE_ADMIN', 'ROLE_USER'],
}

const ok = (data: unknown) => ({ code: 'OK', message: '成功', data, requestId: 'e2e' })
const fail = (code: string, message: string, data: unknown = null) => ({
  code,
  message,
  data,
  requestId: 'e2e',
})

const TPL_ID = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'
const TOKEN_ID = 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb'
const GROUP_ID = 'cccccccc-cccc-cccc-cccc-cccccccccccc'
const TASK_ID = 'dddddddd-dddd-dddd-dddd-dddddddddddd'
const RUN_ID = 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee'
const TARGET_USER_ID = 'ffffffff-ffff-ffff-ffff-ffffffffffff'
const NOW = '2026-12-17T08:00:00Z'

async function installCommonAuthMock(context: BrowserContext) {
  await context.route('**/api/v1/auth/csrf', (route) =>
    route.fulfill({ json: ok({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' }) }),
  )
  await context.route('**/api/v1/auth/refresh', (route) =>
    route.fulfill({ json: ok({ accessToken: 'e2e-access-token', expiresIn: 900, user: USER }) }),
  )
  await context.route('**/api/v1/game-tokens/groups', (route) =>
    route.fulfill({
      json: ok([{ id: GROUP_ID, name: '主力组', tokenIds: [TOKEN_ID] }]),
    }),
  )
  await context.route('**/api/v1/game-tokens', (route) =>
    route.fulfill({
      json: ok([
        {
          id: TOKEN_ID,
          platform: 'wechat',
          accountName: '主力号',
          maskedHint: 'AB****YZ',
          status: 'ACTIVE',
          lastUsedAt: null,
        },
      ]),
    }),
  )
}

test('任务模板校验/删除冲突、定时计划创建/分组快捷勾选/触发 Run、Run 详情日志增量与取消', async ({
  context,
}) => {
  await installCommonAuthMock(context)

  const templates: Array<{
    id: string
    name: string
    kind: string
    config: unknown
    createdAt: string
    updatedAt: string
  }> = [
    {
      id: TPL_ID,
      name: '每日签到',
      kind: 'daily_signin',
      config: { days: 1 },
      createdAt: NOW,
      updatedAt: NOW,
    },
  ]
  const schedules: Array<Record<string, unknown>> = [
    {
      id: TASK_ID,
      templateId: TPL_ID,
      cron: '0 0 12 * * *',
      cronZone: 'Asia/Shanghai',
      nextRunTimes: [
        '2026-12-17T04:00:00Z',
        '2026-12-18T04:00:00Z',
        '2026-12-19T04:00:00Z',
      ],
      status: 'ENABLED',
      targetTokenIds: [TOKEN_ID],
      createdAt: NOW,
      updatedAt: NOW,
    },
  ]
  const createdTemplates: Array<{ name: string; kind: string; config: unknown }> = []
  const createdSchedules: Array<{ templateId: string; cron: string; targetTokenIds: string[] }> = []
  const logCalls: number[] = []
  const requestLog: string[] = []
  let runStatus = 'RUNNING'

  await context.route(/\/api\/v1\/scheduled-tasks(\?.*)?$/, async (route) => {
    const method = route.request().method()
    if (method === 'GET') {
      await route.fulfill({ json: ok(schedules) })
      return
    }
    if (method === 'POST') {
      const body = route.request().postDataJSON() as {
        templateId: string
        cron: string
        targetTokenIds: string[]
      }
      createdSchedules.push(body)
      const created = {
        id: 'dddddddd-0000-0000-0000-000000000001',
        ...body,
        cronZone: 'Asia/Shanghai',
        nextRunTimes: [
          '2026-12-17T00:30:00Z',
          '2026-12-18T00:30:00Z',
          '2026-12-19T00:30:00Z',
        ],
        status: 'ENABLED',
        createdAt: NOW,
        updatedAt: NOW,
      }
      schedules.push(created)
      await route.fulfill({ json: ok(created) })
      return
    }
    await route.continue()
  })

  await context.route('**/api/v1/scheduled-tasks/*/runs', async (route) => {
    requestLog.push(`POST ${new URL(route.request().url()).pathname}`)
    await route.fulfill({
      json: ok({
        id: RUN_ID,
        taskId: TASK_ID,
        scheduledFor: NOW,
        status: 'PENDING',
        workerId: null,
        leaseOwner: null,
        leaseUntil: null,
        startedAt: null,
        finishedAt: null,
      }),
    })
  })

  await context.route('**/api/v1/scheduled-tasks/*/pause', async (route) => {
    const updated = { ...schedules[0], status: 'PAUSED' }
    schedules[0] = updated
    await route.fulfill({ json: ok(updated) })
  })

  await context.route('**/api/v1/scheduled-tasks/*/resume', async (route) => {
    const updated = { ...schedules[0], status: 'ENABLED' }
    schedules[0] = updated
    await route.fulfill({ json: ok(updated) })
  })

  await context.route('**/api/v1/scheduled-tasks/*', async (route) => {
    const method = route.request().method()
    if (method === 'PUT' || method === 'DELETE') {
      await route.fulfill({ json: ok(null) })
      return
    }
    await route.fallback()
  })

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
        config: unknown
      }
      createdTemplates.push(body)
      const created = {
        id: 'aaaaaaaa-0000-0000-0000-000000000002',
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

  await context.route('**/api/v1/task-templates/*', async (route) => {
    if (route.request().method() === 'DELETE') {
      await route.fulfill({
        status: 409,
        json: fail('TASK_TEMPLATE_IN_USE', '任务模板仍被计划任务引用'),
      })
      return
    }
    await route.fallback()
  })

  // SSE 不可用时前端必须降级到 2 秒增量轮询（P5-4）
  let sseAttempts = 0
  await context.route(`**/api/v1/task-runs/${RUN_ID}/events*`, async (route) => {
    sseAttempts += 1
    await route.fulfill({
      status: 404,
      json: fail('NOT_FOUND', 'SSE 不可用'),
    })
  })

  await context.route(`**/api/v1/task-runs/${RUN_ID}/logs*`, async (route) => {
    const afterSeq = Number(new URL(route.request().url()).searchParams.get('afterSeq') ?? '0')
    logCalls.push(afterSeq)
    if (afterSeq === 0) {
      await route.fulfill({
        json: ok([
          { id: 1, seq: 1, level: 'INFO', message: '开始登录游戏', createdAt: NOW },
          { id: 2, seq: 2, level: 'WARN', message: '检测到网络波动', createdAt: NOW },
        ]),
      })
      return
    }
    if (afterSeq === 2 && logCalls.filter((n) => n === 2).length === 1) {
      await route.fulfill({
        json: ok([{ id: 3, seq: 3, level: 'INFO', message: '增量日志已到达', createdAt: NOW }]),
      })
      return
    }
    await route.fulfill({ json: ok([]) })
  })

  await context.route(`**/api/v1/task-runs/${RUN_ID}/cancel`, async (route) => {
    runStatus = 'CANCELED'
    await route.fulfill({
      json: ok({
        id: RUN_ID,
        taskId: TASK_ID,
        scheduledFor: NOW,
        status: runStatus,
        workerId: 'worker-1',
        leaseOwner: 'worker-1',
        leaseUntil: NOW,
        startedAt: NOW,
        finishedAt: NOW,
        steps: [],
      }),
    })
  })

  await context.route(`**/api/v1/task-runs/${RUN_ID}`, async (route) => {
    await route.fulfill({
      json: ok({
        id: RUN_ID,
        taskId: TASK_ID,
        scheduledFor: NOW,
        status: runStatus,
        workerId: 'worker-1',
        leaseOwner: 'worker-1',
        leaseUntil: NOW,
        startedAt: NOW,
        finishedAt: runStatus === 'CANCELED' ? NOW : null,
        steps: [
          {
            id: 'step-1',
            stepNo: 1,
            name: '登录游戏',
            status: 'SUCCEEDED',
            checkpoint: { hp: 100 },
            updatedAt: NOW,
          },
        ],
      }),
    })
  })

  await context.route(/\/api\/v1\/task-runs(\?.*)?$/, async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({
        json: ok({
          records: [
            {
              id: RUN_ID,
              taskId: TASK_ID,
              scheduledFor: NOW,
              status: runStatus,
              workerId: 'worker-1',
              leaseOwner: 'worker-1',
              leaseUntil: NOW,
              startedAt: NOW,
              finishedAt: null,
            },
          ],
          total: 1,
          page: 1,
          size: 20,
        }),
      })
      return
    }
    await route.fallback()
  })

  const page = await context.newPage()
  await page.goto('/tasks/templates')
  await expect(page.getByText('每日签到', { exact: true })).toBeVisible()

  // 模板：非法 JSON 校验（实时报错且禁用保存）+ 创建成功
  await page.getByRole('button', { name: '新建模板' }).click()
  const templateDialog = page.locator('.ant-modal')
  await templateDialog.getByPlaceholder('如 每日签到').fill('帮派战')
  await templateDialog.getByPlaceholder('如 daily_signin').fill('club_battle')
  await templateDialog.locator('textarea').fill('{bad')
  await expect(templateDialog.getByText('配置不是合法的 JSON 文本')).toBeVisible()
  await expect(templateDialog.getByRole('button', { name: /保\s*存/ })).toBeDisabled()
  await templateDialog.locator('textarea').fill('{"rounds":3}')
  await expect(templateDialog.getByRole('button', { name: /保\s*存/ })).toBeEnabled()
  await templateDialog.getByRole('button', { name: /保\s*存/ }).click()
  await expect(page.getByText('任务模板已创建')).toBeVisible()
  await expect(page.getByText('帮派战', { exact: true })).toBeVisible()
  expect(createdTemplates).toEqual([
    { name: '帮派战', kind: 'club_battle', config: { rounds: 3 } },
  ])

  // 模板：被引用删除 409 提示
  await page.getByRole('button', { name: '删除 每日签到' }).click()
  await page.getByRole('button', { name: '确认删除' }).click()
  await expect(page.getByText('该模板仍被定时计划引用')).toBeVisible()

  // 定时计划：分组快捷勾选 + 创建
  await page.goto('/tasks/schedules')
  await expect(page.getByText('每日签到', { exact: true })).toBeVisible()
  await expect(page.getByText('时区：Asia/Shanghai').first()).toBeVisible()
  await expect(page.getByRole('columnheader', { name: '未来 3 次触发' })).toBeVisible()
  await page.getByRole('button', { name: '新建计划' }).click()
  const scheduleDialog = page.locator('.ant-modal')
  const templateSelect = scheduleDialog
    .locator('.ant-form-item')
    .filter({ hasText: '任务模板' })
    .locator('.ant-select')
  await templateSelect.click()
  await page
    .locator('.ant-select-item-option')
    .filter({ hasText: '每日签到' })
    .first()
    .click()
  await scheduleDialog.locator('#cron').fill('0 30 8 * * *')
  await scheduleDialog.getByText('主力组（1）').click()
  await expect(scheduleDialog.getByText(/已选 1 \/ 100/)).toBeVisible()
  await scheduleDialog.getByRole('button', { name: /保\s*存/ }).click()
  await expect(page.getByText('定时计划已创建')).toBeVisible()
  expect(createdSchedules).toEqual([
    { templateId: TPL_ID, cron: '0 30 8 * * *', targetTokenIds: [TOKEN_ID] },
  ])

  // 手动触发 Run → 跳转 Run 详情
  const newScheduleId = 'dddddddd-0000-0000-0000-000000000001'
  await page.getByRole('button', { name: `手动触发计划 ${newScheduleId}` }).click()
  await page.getByRole('button', { name: '立即触发' }).click()
  await expect(page).toHaveURL(new RegExp(`/tasks/runs/${RUN_ID}`))
  expect(requestLog).toContain(`POST /api/v1/scheduled-tasks/${newScheduleId}/runs`)

  // Run 详情：步骤、日志增量轮询（2 秒降级标识）、取消
  await expect(page.getByText('登录游戏', { exact: true })).toBeVisible()
  await expect(page.getByTestId('run-log-mode-tag')).toContainText('轮询降级（2 秒）')
  await expect(page.getByText('开始登录游戏')).toBeVisible()
  await expect(page.getByText('增量日志已到达')).toBeVisible({ timeout: 10_000 })
  expect(sseAttempts).toBeGreaterThanOrEqual(1)
  expect(logCalls[0]).toBe(0)
  expect(logCalls).toContain(2)

  await page.getByRole('button', { name: /取消 Run/ }).click()
  await page.getByRole('button', { name: '确认取消' }).click()
  await expect(page.getByText('Run 已取消')).toBeVisible()
  await expect(page.getByText('已取消', { exact: true })).toBeVisible()

  // 返回列表：按计划筛选 Run 分页
  await page.getByRole('button', { name: '返回执行记录列表' }).click()
  await expect(page).toHaveURL(/\/tasks\/runs/)
  await expect(page.getByText(RUN_ID.slice(0, 8)).first()).toBeVisible()
})

test('个人设置：改密保持会话、云同步 409 冲突处理与重置、管理端审计与踢人', async ({
  context,
}) => {
  await installCommonAuthMock(context)

  const putIfMatches: number[] = []
  const deleteIfMatches: number[] = []
  const auditRequests: string[] = []
  const kickedUsers: string[] = []
  const passwordRequests: Array<{ oldPassword: string; newPassword: string }> = []

  let prefs = { themeMode: 'dark', sidebarCollapsed: false }
  let prefsVersion = 2

  await context.route('**/api/v1/notification-endpoints', (route) =>
    route.fulfill({ json: ok([]) }),
  )

  await context.route('**/api/v1/user-storage', (route) =>
    route.fulfill({
      json: ok([
        { key: 'userPreferences', version: prefsVersion, updatedAt: NOW },
        { key: 'batchSettings', version: 1, updatedAt: NOW },
      ]),
    }),
  )

  await context.route('**/api/v1/user-storage/userPreferences', async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({
        json: ok({ key: 'userPreferences', value: prefs, version: prefsVersion, updatedAt: NOW }),
      })
      return
    }
    if (route.request().method() === 'PUT') {
      const header = Number(route.request().headers()['if-match'])
      putIfMatches.push(header)
      // 首次写入模拟“客户端读取 v2 后云端已被其他终端推进到 v3”的 409 冲突
      if (putIfMatches.length === 1 || header !== prefsVersion) {
        prefs = { themeMode: 'dark', sidebarCollapsed: true }
        prefsVersion = Math.max(prefsVersion, 3)
        await route.fulfill({
          status: 409,
          json: fail('STORAGE_VERSION_CONFLICT', '存储版本冲突，请基于最新版重试', {
            key: 'userPreferences',
            value: prefs,
            version: prefsVersion,
            updatedAt: NOW,
          }),
        })
        return
      }
      const body = route.request().postDataJSON() as { value: unknown }
      prefs = body.value as typeof prefs
      prefsVersion += 1
      await route.fulfill({
        json: ok({ key: 'userPreferences', value: prefs, version: prefsVersion, updatedAt: NOW }),
      })
      return
    }
    if (route.request().method() === 'DELETE') {
      const header = Number(route.request().headers()['if-match'])
      deleteIfMatches.push(header)
      await route.fulfill({ json: ok(null) })
      return
    }
    await route.continue()
  })

  await context.route('**/api/v1/users/me/password', async (route) => {
    const body = route.request().postDataJSON() as { oldPassword: string; newPassword: string }
    passwordRequests.push(body)
    await route.fulfill({
      json: ok({ accessToken: 'rotated-access-token', expiresIn: 900, user: USER }),
    })
  })

  await context.route('**/api/v1/admin/audit-logs*', async (route) => {
    auditRequests.push(route.request().url())
    await route.fulfill({
      json: ok({
        records: [
          {
            id: 1,
            userId: TARGET_USER_ID,
            action: 'TOKEN_REVEAL',
            targetType: 'game_token',
            targetId: TOKEN_ID,
            detail: { maskedHint: 'AB****YZ' },
            requestId: 'req-1',
            ip: '127.0.0.1',
            createdAt: NOW,
          },
        ],
        total: 1,
        page: 1,
        size: 20,
      }),
    })
  })

  await context.route('**/api/v1/admin/users/*/sessions', async (route) => {
    kickedUsers.push(new URL(route.request().url()).pathname)
    await route.fulfill({ json: ok(null) })
  })

  const page = await context.newPage()
  await page.goto('/settings')
  await expect(page.getByText('个人资料')).toBeVisible()
  await expect(page.getByText('v2', { exact: true }).first()).toBeVisible()

  // 改密：保持当前会话（新 token 仅内存）
  await page.getByPlaceholder('输入当前登录密码', { exact: true }).fill('Admin123456')
  await page.getByPlaceholder('输入新密码', { exact: true }).fill('NewPass1234')
  await page.getByPlaceholder('再次输入新密码', { exact: true }).fill('NewPass1234')
  await page.getByRole('button', { name: '保存新密码' }).click()
  await expect(page.getByText('密码已修改，当前会话保持可用')).toBeVisible()
  expect(passwordRequests).toEqual([{ oldPassword: 'Admin123456', newPassword: 'NewPass1234' }])
  await expect(page).toHaveURL(/\/settings/)

  // 云同步 409 冲突：重试覆盖保存
  await page.getByRole('button', { name: /同步本地偏好到云端/ }).click()
  await expect(page.getByText('保存冲突（409）')).toBeVisible()
  await expect(page.getByText(/服务端 v3/)).toBeVisible()
  await page.getByRole('button', { name: '重试覆盖保存' }).click()
  await expect(page.getByText('已基于服务端最新版本覆盖保存')).toBeVisible()
  expect(putIfMatches).toEqual([2, 3])

  // 重置云端偏好（携带最新版本 v4 的 If-Match）
  await page.getByRole('button', { name: /重置云端偏好/ }).click()
  await page.getByRole('button', { name: '确认重置' }).click()
  await expect(page.getByText('云端偏好已重置')).toBeVisible()
  expect(deleteIfMatches).toEqual([4])

  // 管理端审计日志：过滤条件与详情展开
  await page.goto('/admin/audit-logs')
  await expect(page.getByText('TOKEN_REVEAL', { exact: true })).toBeVisible()
  await page.locator('.ant-select input').first().fill('TOKEN_REVEAL')
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: /查询/ }).click()
  await expect
    .poll(() => auditRequests.some((url) => url.includes('action=TOKEN_REVEAL')))
    .toBe(true)
  await page.getByRole('button', { name: '展开行' }).click()
  await expect(page.getByText('"maskedHint": "AB****YZ"')).toBeVisible()

  // 管理端踢人：UUID 校验通过后确认踢下线
  await page.goto('/admin/users')
  await page.getByPlaceholder('00000000-0000-0000-0000-000000000000').fill('bad-id')
  await expect(page.getByText('请输入合法的 UUID 格式用户 ID')).toBeVisible()
  await page.getByPlaceholder('00000000-0000-0000-0000-000000000000').fill(TARGET_USER_ID)
  await page.getByRole('button', { name: /强制全端下线/ }).click()
  await page.getByRole('button', { name: '确认踢下线' }).click()
  await expect(page.getByText('已强制该用户全端下线')).toBeVisible()
  expect(kickedUsers).toEqual([`/api/v1/admin/users/${TARGET_USER_ID}/sessions`])

  // 红线：平台 Token 不落浏览器存储
  const persisted = await page.evaluate(
    () => JSON.stringify(localStorage) + JSON.stringify(sessionStorage),
  )
  expect(persisted).not.toContain('e2e-access-token')
  expect(persisted).not.toContain('rotated-access-token')
})

test('个人设置：Webhook 通知端点新增、脱敏展示（不回显明文 URL）、启停、编辑与删除', async ({
  context,
}) => {
  await installCommonAuthMock(context)

  const secretUrl = 'https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=SECRET-HOOK-9F2A'
  let endpoints: Array<{
    id: string
    name: string
    kind: string
    enabled: boolean
    targetHost: string
    targetHint: string
    createdAt: string
    updatedAt: string
  }> = []
  const createdPayloads: Array<{ name: string; kind: string; url: string; enabled?: boolean }> = []
  const updatedPayloads: Array<{ id: string; name?: string; url?: string; enabled?: boolean }> = []

  await context.route('**/api/v1/user-storage', (route) => route.fulfill({ json: ok([]) }))
  await context.route('**/api/v1/user-storage/userPreferences', (route) =>
    route.fulfill({ status: 404, json: fail('STORAGE_NOT_FOUND', '存储键不存在') }),
  )

  await context.route(/\/api\/v1\/notification-endpoints(\/[^/?]+)?$/, async (route) => {
    const req = route.request()
    const method = req.method()
    const pathname = new URL(req.url()).pathname

    if (pathname === '/api/v1/notification-endpoints' && method === 'GET') {
      await route.fulfill({ json: ok(endpoints) })
      return
    }
    if (pathname === '/api/v1/notification-endpoints' && method === 'POST') {
      const body = req.postDataJSON() as { name: string; kind: string; url: string; enabled?: boolean }
      createdPayloads.push(body)
      const created = {
        id: '99999999-9999-9999-9999-999999999999',
        name: body.name,
        kind: body.kind,
        enabled: body.enabled ?? true,
        targetHost: 'qyapi.weixin.qq.com',
        targetHint: '****9F2A',
        createdAt: NOW,
        updatedAt: NOW,
      }
      endpoints = [created, ...endpoints]
      await route.fulfill({ json: ok(created) })
      return
    }
    const idMatch = pathname.match(/^\/api\/v1\/notification-endpoints\/([^/]+)$/)
    if (idMatch && method === 'PUT') {
      const id = idMatch[1]
      const body = req.postDataJSON() as { name?: string; url?: string; enabled?: boolean }
      updatedPayloads.push({ id, ...body })
      endpoints = endpoints.map((item) =>
        item.id === id
          ? {
              ...item,
              name: body.name ?? item.name,
              enabled: body.enabled ?? item.enabled,
              updatedAt: NOW,
            }
          : item,
      )
      await route.fulfill({ json: ok(endpoints.find((item) => item.id === id)) })
      return
    }
    if (idMatch && method === 'DELETE') {
      const id = idMatch[1]
      endpoints = endpoints.filter((item) => item.id !== id)
      await route.fulfill({ json: ok(null) })
      return
    }
    await route.continue()
  })

  const page = await context.newPage()
  await page.goto('/settings')

  await expect(page.getByText('异常告警通知（Webhook）')).toBeVisible()
  await expect(page.getByText('尚未配置告警 Webhook')).toBeVisible()

  // 1) 新增端点
  await page.getByRole('button', { name: /新增通知端点/ }).click()
  const dialog = page.getByRole('dialog', { name: '新增通知端点' })
  await expect(dialog).toBeVisible()
  await dialog.getByLabel('端点名称').fill('运维企微群')
  await dialog.getByLabel(/Webhook 地址/).fill(secretUrl)
  await dialog.getByRole('button', { name: /保\s*存/ }).click()

  await expect(page.getByText('通知端点已加密保存')).toBeVisible()
  expect(createdPayloads).toHaveLength(1)
  expect(createdPayloads[0]).toMatchObject({
    name: '运维企微群',
    kind: 'WECOM',
    url: secretUrl,
    enabled: true,
  })

  // 2) 列表仅展示脱敏目标，DOM 与浏览器存储绝不含完整明文 URL
  const endpointRow = page.getByRole('row', { name: /运维企微群/ })
  await expect(endpointRow).toBeVisible()
  await expect(endpointRow.getByText('企业微信')).toBeVisible()
  await expect(endpointRow.getByText('qyapi.weixin.qq.com (****9F2A)')).toBeVisible()
  const bodyText = await page.locator('body').innerText()
  expect(bodyText).not.toContain('SECRET-HOOK-9F2A')

  // 3) 行内切换停用
  const toggle = page.getByRole('switch', { name: '启停通知端点 运维企微群' })
  await expect(toggle).toBeChecked()
  await toggle.click()
  await expect(toggle).not.toBeChecked()
  expect(updatedPayloads[0]).toMatchObject({ enabled: false })

  // 4) 编辑改名（留空 URL 不覆盖）
  await page.getByRole('button', { name: '编辑通知端点 运维企微群' }).click()
  const editDialog = page.getByRole('dialog', { name: '编辑通知端点' })
  await expect(editDialog).toBeVisible()
  await editDialog.getByLabel('端点名称').fill('值班告警群')
  await editDialog.getByRole('button', { name: /保\s*存/ }).click()
  await expect(page.getByText('值班告警群')).toBeVisible()
  expect(updatedPayloads[1]).toMatchObject({ name: '值班告警群' })
  expect(updatedPayloads[1].url).toBeUndefined()

  // 5) 删除端点
  await page.getByRole('button', { name: '删除通知端点 值班告警群' }).click()
  await page.getByRole('button', { name: '确认删除' }).click()
  await expect(page.getByText('通知端点已删除')).toBeVisible()
  await expect(page.getByText('尚未配置告警 Webhook')).toBeVisible()
})

