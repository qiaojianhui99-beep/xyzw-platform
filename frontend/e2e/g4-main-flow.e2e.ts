import { expect, test, type BrowserContext, type Page } from '@playwright/test'

const USER = {
  userId: '00000000-0000-0000-0000-000000000001',
  username: 'admin',
  displayName: '管理员',
  roles: ['ROLE_ADMIN', 'ROLE_USER'],
}

const ok = (data: unknown) => ({ code: 'OK', message: '成功', data, requestId: 'e2e' })
const EMPTY_DASHBOARD = {
  activeTokens: 0,
  expiredTokens: 0,
  revokedTokens: 0,
  totalTokens: 0,
  enabledSchedules: 0,
  totalSchedules: 0,
  last24Hours: { total: 0, succeeded: 0, failed: 0, timeout: 0, canceled: 0, pendingOrRunning: 0 },
  last7Days: [],
  recentRuns: [],
  unknownSteps: 0,
  unknownRuns: 0,
}
const fail = (code: string, message: string, data: unknown = null) => ({
  code,
  message,
  data,
  requestId: 'e2e',
})

const NOW = '2026-12-17T08:00:00Z'
const SESSION_ID = '11111111-1111-1111-1111-111111111111'
const GROUP_ID = '22222222-2222-2222-2222-222222222222'
const TOKEN_1 = '33333333-3333-3333-3333-333333333331'
const TOKEN_2 = '33333333-3333-3333-3333-333333333332'
const TPL_ID = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'
const TASK_ID = 'dddddddd-dddd-dddd-dddd-dddddddddddd'
const RUN_ID = 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee'
const RAW_SECRET = 'SECRET-CREDENTIAL-DO-NOT-PERSIST'

type MockToken = {
  id: string
  platform: string
  accountName: string
  maskedHint: string
  status: string
  lastUsedAt: string | null
}

type MockGroup = { id: string; name: string; tokenIds: string[] }
type MockTemplate = {
  id: string
  name: string
  kind: string
  config: unknown
  createdAt: string
  updatedAt: string
}
type MockSchedule = {
  id: string
  templateId: string
  cron: string
  status: string
  targetTokenIds: string[]
  createdAt: string
  updatedAt: string
}
type MockRun = {
  id: string
  taskId: string
  scheduledFor: string
  status: string
  workerId: string | null
  leaseOwner: string | null
  leaseUntil: string | null
  startedAt: string | null
  finishedAt: string | null
}
type MockStorageEntry = { key: string; value: unknown; version: number; updatedAt: string }
type MockAuditLog = {
  id: number
  userId: string
  action: string
  targetType: string
  targetId: string
  detail: unknown
  requestId: string
  ip: string
  createdAt: string
}
type SeenRequest = { method: string; path: string; authorization: string }

async function installG4MockBackend(context: BrowserContext) {
  let refreshAvailable = false
  let refreshCalls = 0
  let loginCalls = 0
  let prefsVersion = 2
  let prefs: Record<string, unknown> = { themeMode: 'dark', sidebarCollapsed: false }
  let conflictInjected = false

  const tokens: MockToken[] = []
  const groups: MockGroup[] = []
  const templates: MockTemplate[] = []
  const schedules: MockSchedule[] = []
  const runs: MockRun[] = []
  const auditLogs: MockAuditLog[] = []
  const seen: SeenRequest[] = []
  const unexpected: string[] = []
  const prefsPutIfMatches: number[] = []
  const passwordRequests: Array<{ oldPassword: string; newPassword: string }> = []
  let auditId = 0

  const storageEntries = new Map<string, MockStorageEntry>([
    ['userPreferences', { key: 'userPreferences', value: prefs, version: prefsVersion, updatedAt: NOW }],
    ['batchSettings', { key: 'batchSettings', value: { batchSize: 3 }, version: 1, updatedAt: NOW }],
  ])

  const addAudit = (action: string, targetType: string, targetId: string, detail: unknown) => {
    auditId += 1
    auditLogs.push({
      id: auditId,
      userId: USER.userId,
      action,
      targetType,
      targetId,
      detail,
      requestId: `req-${auditId}`,
      ip: '127.0.0.1',
      createdAt: NOW,
    })
  }

  await context.route('**/api/v1/**', async (route) => {
    const request = route.request()
    const method = request.method()
    const url = new URL(request.url())
    const path = url.pathname.replace(/^\/api\/v1/, '')
    const authorization = request.headers().authorization ?? ''
    seen.push({ method, path, authorization })

    const fulfillOk = (data: unknown) => route.fulfill({ json: ok(data) })
    const fulfillFail = (status: number, code: string, message: string, data: unknown = null) =>
      route.fulfill({ status, json: fail(code, message, data) })

    if (path === '/auth/csrf') {
      await route.fulfill({
        json: ok({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' }),
        headers: { 'set-cookie': 'XSRF-TOKEN=e2e-csrf; Path=/' },
      })
      return
    }

    if (path === '/dashboard/overview') {
      await fulfillOk(EMPTY_DASHBOARD)
      return
    }

    if (path === '/auth/refresh' && method === 'POST') {
      refreshCalls += 1
      if (!refreshAvailable) {
        await fulfillFail(401, 'AUTH_REFRESH_INVALID', '刷新会话不存在')
        return
      }
      await fulfillOk({ accessToken: 'recovered-access-token', expiresIn: 900, user: USER })
      return
    }

    if (path === '/auth/login' && method === 'POST') {
      loginCalls += 1
      refreshAvailable = true
      await fulfillOk({ accessToken: 'login-access-token', expiresIn: 900, user: USER })
      return
    }

    if (path === '/auth/logout' && method === 'POST') {
      refreshAvailable = false
      await fulfillOk(null)
      return
    }

    if (path === '/users/me' && method === 'GET') {
      await fulfillOk(USER)
      return
    }

    if (path === '/users/me/password' && method === 'POST') {
      const body = request.postDataJSON() as { oldPassword: string; newPassword: string }
      passwordRequests.push(body)
      await fulfillOk({ accessToken: 'rotated-access-token', expiresIn: 900, user: USER })
      return
    }

    if (path === '/game-tokens' && method === 'GET') {
      await fulfillOk(tokens)
      return
    }

    if (path === '/game-tokens/groups' && method === 'GET') {
      await fulfillOk(groups)
      return
    }

    if (path === '/game-tokens/groups' && method === 'POST') {
      const body = request.postDataJSON() as { name: string }
      const group: MockGroup = { id: GROUP_ID, name: body.name, tokenIds: [] }
      groups.push(group)
      await fulfillOk(group)
      return
    }

    if (/^\/game-tokens\/groups\/[^/]+\/members$/.test(path) && method === 'POST') {
      const body = request.postDataJSON() as { tokenId: string }
      const group = groups[0]
      if (group && !group.tokenIds.includes(body.tokenId)) group.tokenIds.push(body.tokenId)
      await fulfillOk(null)
      return
    }

    if (path === '/game-tokens/wechat-qr/sessions' && method === 'POST') {
      await fulfillOk({
        sessionId: SESSION_ID,
        status: 'PENDING',
        qrImageDataUrl:
          'data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHdpZHRoPSIxMDAiIGhlaWdodD0iMTAwIj48cmVjdCB3aWR0aD0iMTAwIiBoZWlnaHQ9IjEwMCIgZmlsbD0iIzJiNTRkNCIvPjwvc3ZnPg==',
        expiresInSeconds: 120,
        nickname: null,
        roles: [],
      })
      return
    }

    if (path === `/game-tokens/wechat-qr/sessions/${SESSION_ID}` && method === 'GET') {
      await fulfillOk({
        sessionId: SESSION_ID,
        status: 'CONFIRMED',
        qrImageDataUrl: null,
        expiresInSeconds: 300,
        nickname: '测试微信',
        roles: [
          {
            roleId: 'role-101',
            serverId: 1000127,
            serverNum: 100,
            roleIndex: 1,
            serverName: '100服',
            name: '咸鱼大侠',
            power: 99999,
          },
          {
            roleId: 'role-102',
            serverId: 1000128,
            serverNum: 101,
            roleIndex: 2,
            serverName: '101服',
            name: '铁匠铺老板',
            power: 88888,
          },
        ],
      })
      return
    }

    if (path === `/game-tokens/wechat-qr/sessions/${SESSION_ID}` && method === 'DELETE') {
      await fulfillOk(null)
      return
    }

    if (path === `/game-tokens/wechat-qr/sessions/${SESSION_ID}/confirm` && method === 'POST') {
      const body = request.postDataJSON() as {
        selections: Array<{ roleId: string; serverId: number; accountName: string }>
      }
      const created: MockToken[] = body.selections.map((selection, index) => ({
        id: index === 0 ? TOKEN_1 : TOKEN_2,
        platform: 'wechat',
        accountName: selection.accountName,
        maskedHint: 'SEC****IST',
        status: 'ACTIVE',
        lastUsedAt: null,
      }))
      tokens.push(...created)
      addAudit('TOKEN_IMPORT', 'game_token', created[0]?.id ?? TOKEN_1, {
        platform: 'wechat',
        count: created.length,
      })
      await fulfillOk(created)
      return
    }

    if (/^\/game-tokens\/[^/]+\/reveal$/.test(path) && method === 'POST') {
      const tokenId = path.split('/')[2]
      const token = tokens.find((item) => item.id === tokenId)
      if (!token) {
        await fulfillFail(404, 'GAME_TOKEN_NOT_FOUND', '账号不存在')
        return
      }
      addAudit('TOKEN_REVEAL', 'game_token', token.id, { maskedHint: token.maskedHint })
      await fulfillOk({
        id: token.id,
        platform: token.platform,
        accountName: token.accountName,
        credential: RAW_SECRET,
      })
      return
    }

    if (/^\/game-tokens\/[^/]+$/.test(path) && method === 'DELETE') {
      const tokenId = path.split('/')[2]
      const index = tokens.findIndex((item) => item.id === tokenId)
      if (index >= 0) tokens.splice(index, 1)
      for (const group of groups) {
        group.tokenIds = group.tokenIds.filter((id) => id !== tokenId)
      }
      await fulfillOk(null)
      return
    }

    if (path === '/task-templates' && method === 'GET') {
      await fulfillOk(templates)
      return
    }

    if (path === '/task-templates' && method === 'POST') {
      const body = request.postDataJSON() as { name: string; kind: string; config: unknown }
      const created: MockTemplate = { id: TPL_ID, ...body, createdAt: NOW, updatedAt: NOW }
      templates.push(created)
      await fulfillOk(created)
      return
    }

    if (path === '/scheduled-tasks' && method === 'GET') {
      await fulfillOk(schedules)
      return
    }

    if (path === '/scheduled-tasks' && method === 'POST') {
      const body = request.postDataJSON() as {
        templateId: string
        cron: string
        targetTokenIds: string[]
      }
      const created: MockSchedule = {
        id: TASK_ID,
        ...body,
        status: 'ENABLED',
        createdAt: NOW,
        updatedAt: NOW,
      }
      schedules.push(created)
      await fulfillOk(created)
      return
    }

    if (/^\/scheduled-tasks\/[^/]+\/runs$/.test(path) && method === 'POST') {
      const run: MockRun = {
        id: RUN_ID,
        taskId: TASK_ID,
        scheduledFor: NOW,
        status: 'PENDING',
        workerId: null,
        leaseOwner: null,
        leaseUntil: null,
        startedAt: null,
        finishedAt: null,
      }
      runs.push(run)
      await fulfillOk(run)
      return
    }

    if (path === '/task-runs/batch' && method === 'GET') {
      await fulfillOk({ records: [], total: 0, page: 1, size: 1 })
      return
    }
    if (path === '/task-runs' && method === 'GET') {
      await fulfillOk({ records: runs, total: runs.length, page: 1, size: 20 })
      return
    }

    if (path === `/task-runs/${RUN_ID}/events` && method === 'GET') {
      // Phase 5 P5-4：SSE 流式日志（文本一次性返回后正常结束，前端按 seq 去重展示）
      const streamBody =
        ':stream-open\n\n' +
        'event:log\nid:1\ndata:{"id":1,"seq":1,"level":"INFO","message":"开始登录游戏","createdAt":"2026-12-17T00:00:00Z"}\n\n' +
        'event:log\nid:2\ndata:{"id":2,"seq":2,"level":"INFO","message":"角色登录成功","createdAt":"2026-12-17T00:00:00Z"}\n\n'
      await route.fulfill({
        status: 200,
        headers: { 'content-type': 'text/event-stream; charset=utf-8', 'x-accel-buffering': 'no' },
        body: streamBody,
      })
      return
    }

    if (path === `/task-runs/${RUN_ID}/logs` && method === 'GET') {
      const afterSeq = Number(url.searchParams.get('afterSeq') ?? '0')
      if (afterSeq === 0) {
        await fulfillOk([
          { id: 1, seq: 1, level: 'INFO', message: '开始登录游戏', createdAt: NOW },
          { id: 2, seq: 2, level: 'INFO', message: '角色登录成功', createdAt: NOW },
        ])
      } else {
        await fulfillOk([])
      }
      return
    }

    if (path === `/task-runs/${RUN_ID}` && method === 'GET') {
      await fulfillOk({
        id: RUN_ID,
        taskId: TASK_ID,
        scheduledFor: NOW,
        status: 'RUNNING',
        workerId: 'worker-1',
        leaseOwner: 'worker-1',
        leaseUntil: NOW,
        startedAt: NOW,
        finishedAt: null,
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
      })
      return
    }

    if (path === '/notification-endpoints' && method === 'GET') {
      await fulfillOk([])
      return
    }

    if (path === '/user-storage' && method === 'GET') {
      await fulfillOk(
        Array.from(storageEntries.values()).map(({ key, version, updatedAt }) => ({
          key,
          version,
          updatedAt,
        })),
      )
      return
    }

    if (path === '/user-storage/userPreferences' && method === 'GET') {
      await fulfillOk(storageEntries.get('userPreferences'))
      return
    }

    if (path === '/user-storage/userPreferences' && method === 'PUT') {
      const ifMatch = Number(request.headers()['if-match'])
      prefsPutIfMatches.push(ifMatch)
      if (!conflictInjected) {
        conflictInjected = true
        prefsVersion = 3
        prefs = { themeMode: 'dark', sidebarCollapsed: true }
        const serverEntry: MockStorageEntry = {
          key: 'userPreferences',
          value: prefs,
          version: prefsVersion,
          updatedAt: NOW,
        }
        storageEntries.set('userPreferences', serverEntry)
        await fulfillFail(409, 'STORAGE_VERSION_CONFLICT', '存储版本冲突，请基于最新版重试', serverEntry)
        return
      }
      if (ifMatch !== prefsVersion) {
        const serverEntry = storageEntries.get('userPreferences')
        await fulfillFail(409, 'STORAGE_VERSION_CONFLICT', '存储版本冲突，请基于最新版重试', serverEntry)
        return
      }
      const body = request.postDataJSON() as { value: unknown }
      prefs = body.value as Record<string, unknown>
      prefsVersion += 1
      const saved: MockStorageEntry = {
        key: 'userPreferences',
        value: prefs,
        version: prefsVersion,
        updatedAt: NOW,
      }
      storageEntries.set('userPreferences', saved)
      await fulfillOk(saved)
      return
    }

    if (path === '/admin/audit-logs' && method === 'GET') {
      const records = [...auditLogs].reverse()
      await fulfillOk({ records, total: records.length, page: 1, size: 20 })
      return
    }

    if (/^\/admin\/users\/[^/]+\/sessions$/.test(path) && method === 'DELETE') {
      await fulfillOk(null)
      return
    }

    unexpected.push(`${method} ${path}`)
    await fulfillFail(404, 'E2E_UNMOCKED', `未模拟接口：${method} ${path}`)
  })

  return {
    seen,
    unexpected,
    prefsPutIfMatches,
    passwordRequests,
    get refreshCalls() {
      return refreshCalls
    },
    get loginCalls() {
      return loginCalls
    },
  }
}

async function readBrowserStorage(page: Page): Promise<string> {
  return page.evaluate(async () => {
    const local = Object.fromEntries(Array.from({ length: localStorage.length }, (_, i) => {
      const key = localStorage.key(i) ?? ''
      return [key, localStorage.getItem(key)]
    }))
    const session = Object.fromEntries(Array.from({ length: sessionStorage.length }, (_, i) => {
      const key = sessionStorage.key(i) ?? ''
      return [key, sessionStorage.getItem(key)]
    }))

    const indexed: Record<string, unknown> = {}
    const databases = typeof indexedDB.databases === 'function' ? await indexedDB.databases() : []
    for (const info of databases) {
      if (!info.name) continue
      const db = await new Promise<IDBDatabase>((resolve, reject) => {
        const request = indexedDB.open(info.name as string)
        request.onsuccess = () => resolve(request.result)
        request.onerror = () => reject(request.error)
      })
      const storeNames = Array.from(db.objectStoreNames)
      const stores: Record<string, unknown> = {}
      for (const storeName of storeNames) {
        stores[storeName] = await new Promise<unknown>((resolve, reject) => {
          const request = db.transaction(storeName).objectStore(storeName).getAll()
          request.onsuccess = () => resolve(request.result)
          request.onerror = () => reject(request.error)
        })
      }
      indexed[info.name] = stores
      db.close()
    }

    return JSON.stringify({ local, session, indexed })
  })
}

test('G4 主流程：登录恢复、微信扫码、任务执行、云同步、审计与登出', async ({ context }) => {
  const state = await installG4MockBackend(context)
  const page = await context.newPage()

  // 1. 未登录启动 → 登录页 → 登录成功
  await page.goto('/')
  await expect(page).toHaveURL(/\/login$/)
  await expect(page.locator('input[autocomplete="username"]').first()).toBeVisible()
  await page.locator('input[autocomplete="username"]').first().fill('admin')
  await page.locator('input[autocomplete="current-password"]').first().fill('Admin123456')
  await page.getByRole('button', { name: /登\s*录/ }).click()
  await expect(page).toHaveURL(/\/$/)
  await expect(page.getByRole('heading', { name: 'xyzw-helper-v2 控制台' })).toBeVisible()
  expect(state.loginCalls).toBe(1)

  // 2. 刷新页面 → 仅通过 HttpOnly Refresh Cookie 静默恢复会话
  const refreshBeforeReload = state.refreshCalls
  await page.reload()
  await expect(page.getByRole('heading', { name: 'xyzw-helper-v2 控制台' })).toBeVisible()
  await expect.poll(() => state.refreshCalls).toBeGreaterThan(refreshBeforeReload)
  await expect
    .poll(() => state.seen.some((request) =>
      request.path === '/dashboard/overview' && request.authorization === 'Bearer recovered-access-token'))
    .toBe(true)

  // 刷新后切到深色主题，覆盖 Token / 任务 / 设置 / 审计页的深色渲染
  await page.getByRole('button', { name: '切换深色主题' }).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')

  // 3. 唯一合法入口：微信扫码导入两个角色
  await page.getByRole('button', { name: /微信扫码添加账号/ }).first().click()
  await expect(page).toHaveURL(/\/tokens/)
  await expect(page.getByText('微信扫码添加游戏账号')).toBeVisible()
  await expect(page.getByText(/扫码成功/)).toBeVisible({ timeout: 10_000 })
  await expect(page.getByText('咸鱼大侠', { exact: true })).toBeVisible()
  await expect(page.getByText('铁匠铺老板', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: /确认加密入库/ }).click()
  await expect(page.getByText('咸鱼大侠-1-role-101', { exact: true })).toBeVisible()
  await expect(page.getByText('铁匠铺老板-2-role-102', { exact: true })).toBeVisible()

  // 4. 分组绑定、软删除与受限查看（关闭即清空）
  await page.getByRole('button', { name: /分组管理/ }).click()
  await page.getByPlaceholder(/输入新分组名称/).fill('主力号')
  await page.getByRole('button', { name: /新建分组/ }).click()
  await expect(page.locator('.ant-drawer').getByText('主力号', { exact: true })).toBeVisible()
  const memberCheckbox = page.locator('.ant-drawer').getByRole('checkbox').first()
  await memberCheckbox.click()
  await expect(memberCheckbox).toBeChecked()
  await page.locator('.ant-drawer-close').click()

  await page.getByRole('button', { name: '删除 铁匠铺老板-2-role-102' }).click()
  await page.getByRole('button', { name: '确认删除' }).click()
  await expect(page.getByText('铁匠铺老板-2-role-102', { exact: true })).toHaveCount(0)

  await page.getByRole('button', { name: '查看 咸鱼大侠-1-role-101 明文' }).click()
  await page.getByRole('button', { name: /确认查看/ }).click()
  await expect(page.locator('textarea:not([aria-hidden="true"])')).toHaveValue(RAW_SECRET)
  await page.getByRole('button', { name: '关闭并清除内存' }).click()
  await expect(page.getByText(RAW_SECRET)).toHaveCount(0)

  // 5. 任务模板 → 定时计划（分组快捷勾选）→ 手动触发 Run 与日志
  await page.goto('/tasks/templates')
  await page.getByRole('button', { name: '新建模板' }).first().click()
  const templateDialog = page.locator('.ant-modal').filter({ hasText: '新建任务模板' })
  await templateDialog.getByPlaceholder('如 每日签到').fill('每日签到')
  await templateDialog.getByPlaceholder('如 daily_signin').fill('daily_signin')
  await templateDialog.locator('textarea').fill('{"days":1}')
  await templateDialog.getByRole('button', { name: /保\s*存/ }).click()
  await expect(page.getByText('任务模板已创建')).toBeVisible()
  await expect(page.getByText('每日签到', { exact: true })).toBeVisible()

  await page.goto('/tasks/schedules')
  await page.getByRole('button', { name: '新建计划' }).first().click()
  const scheduleDialog = page.locator('.ant-modal').filter({ hasText: '新建定时计划' })
  const templateSelect = scheduleDialog
    .locator('.ant-form-item')
    .filter({ hasText: '任务模板' })
    .locator('.ant-select')
  await templateSelect.click()
  await page.locator('.ant-select-item-option').filter({ hasText: '每日签到' }).first().click()
  await scheduleDialog.locator('#cron').fill('0 30 8 * * *')
  await scheduleDialog.getByText('主力号（1）').click()
  await expect(scheduleDialog.getByText(/已选 1 \/ 100/)).toBeVisible()
  await scheduleDialog.getByRole('button', { name: /保\s*存/ }).click()
  await expect(page.getByText('定时计划已创建')).toBeVisible()

  await page.getByRole('button', { name: `手动触发计划 ${TASK_ID}` }).click()
  await page.getByRole('button', { name: '立即触发' }).click()
  await expect(page).toHaveURL(new RegExp(`/tasks/runs/${RUN_ID}`))
  await expect(page.getByText('登录游戏', { exact: true })).toBeVisible()
  await expect(page.getByText('开始登录游戏')).toBeVisible()
  await expect(page.getByText('角色登录成功')).toBeVisible()
  const sseRequest = state.seen.find(
    (request) => request.path === `/task-runs/${RUN_ID}/events` && request.method === 'GET',
  )
  expect(sseRequest).toBeTruthy()
  expect(sseRequest?.authorization).toMatch(/^Bearer /)
  expect(sseRequest?.path).not.toContain('token=')

  // 6. 个人设置：改密保持会话 + 云同步 409 冲突重试覆盖
  await page.goto('/settings')
  await expect(page.getByText('个人资料')).toBeVisible()
  await page.getByPlaceholder('输入当前登录密码', { exact: true }).fill('Admin123456')
  await page.getByPlaceholder('输入新密码', { exact: true }).fill('NewPass1234')
  await page.getByPlaceholder('再次输入新密码', { exact: true }).fill('NewPass1234')
  await page.getByRole('button', { name: '保存新密码' }).click()
  await expect(page.getByText('密码已修改，当前会话保持可用')).toBeVisible()
  expect(state.passwordRequests).toEqual([{ oldPassword: 'Admin123456', newPassword: 'NewPass1234' }])

  await page.getByRole('button', { name: /同步本地偏好到云端/ }).click()
  await expect(page.getByText('保存冲突（409）')).toBeVisible()
  await expect(page.getByText(/服务端 v3/)).toBeVisible()
  await page.getByRole('button', { name: '重试覆盖保存' }).click()
  await expect(page.getByText('已基于服务端最新版本覆盖保存')).toBeVisible()
  expect(state.prefsPutIfMatches).toEqual([2, 3])
  await expect
    .poll(() => state.seen.some((request) =>
      request.path === '/user-storage/userPreferences'
      && request.method === 'PUT'
      && request.authorization === 'Bearer rotated-access-token'))
    .toBe(true)

  // 7. 管理员审计：查看扫码导入与受限查看记录
  await page.goto('/admin/audit-logs')
  await expect(page.getByText('TOKEN_IMPORT', { exact: true })).toBeVisible()
  await expect(page.getByText('TOKEN_REVEAL', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '展开行' }).first().click()
  await expect(page.getByText(/"maskedHint"/).first()).toBeVisible()

  // 8. 登出前切回浅色主题，确认主题切换双向生效
  await page.getByRole('button', { name: '切换浅色主题' }).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')

  // 9. 登出 → 回到登录页；再刷新仍保持未登录
  const userMenuButton = page.locator('header').getByRole('button').filter({ hasText: '管理员' }).first()
  await userMenuButton.click()
  await page.getByText('退出登录', { exact: true }).click()
  await expect(page).toHaveURL(/\/login$/)
  await expect(page.locator('input[autocomplete="username"]').first()).toBeVisible()
  await page.reload()
  await expect(page).toHaveURL(/\/login$/)

  // 10. 红线：平台 Token、改密参数与游戏明文均不进入浏览器持久化存储
  const persisted = await readBrowserStorage(page)
  expect(persisted).not.toContain('login-access-token')
  expect(persisted).not.toContain('recovered-access-token')
  expect(persisted).not.toContain('rotated-access-token')
  expect(persisted).not.toContain(RAW_SECRET)
  expect(persisted).not.toContain('Admin123456')
  expect(persisted).not.toContain('NewPass1234')

  expect(state.unexpected).toEqual([])
  const protectedPaths = ['/game-tokens', '/task-templates', '/scheduled-tasks', '/task-runs', '/user-storage', '/admin/']
  const unauthenticatedProtected = state.seen.filter((request) =>
    protectedPaths.some((prefix) => request.path.startsWith(prefix)) && !request.authorization.startsWith('Bearer '))
  expect(unauthenticatedProtected).toEqual([])
})