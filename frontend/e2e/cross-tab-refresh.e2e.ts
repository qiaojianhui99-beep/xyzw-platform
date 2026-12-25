import { expect, test, type BrowserContext, type Page } from '@playwright/test'

const USER = {
  userId: '00000000-0000-0000-0000-000000000001',
  username: 'admin',
  displayName: '管理员',
  roles: ['ROLE_ADMIN', 'ROLE_USER'],
}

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

function ok(data: unknown) {
  return { code: 'OK', message: '成功', data, requestId: 'e2e' }
}

function fail(code: string) {
  return { code, message: code, data: null, requestId: 'e2e' }
}

interface RefreshProbe {
  phase: 'boot' | 'concurrent'
  refreshCalls: number
  meCallsWithFreshToken: number
}

/**
 * 用 context 级路由模拟后端：
 * - boot 阶段任意次 refresh 都发 boot-token；
 * - concurrent 阶段只允许一次 refresh（返回 fresh-token），后续调用按后端轮换语义返回
 *   AUTH_REFRESH_INVALID，同时 /users/me 对 boot-token 返回 401 AUTH_ACCESS_EXPIRED。
 */
async function installMockBackend(context: BrowserContext): Promise<RefreshProbe> {
  const probe: RefreshProbe = { phase: 'boot', refreshCalls: 0, meCallsWithFreshToken: 0 }

  // 概览页挂载后会拉取业务列表统计，避免在纯 mock 测试中穿透到本机后端触发 401。
  await context.route('**/api/v1/game-tokens', (route) => route.fulfill({ json: ok([]) }))
  await context.route('**/api/v1/game-tokens/groups', (route) => route.fulfill({ json: ok([]) }))
  await context.route('**/api/v1/task-runs/batch**', (route) =>
    route.fulfill({ json: ok({ records: [], total: 0 }) }),
  )
  await context.route(/\/api\/v1\/task-templates(\?.*)?$/, (route) => route.fulfill({ json: ok([]) }))
  await context.route(/\/api\/v1\/scheduled-tasks(\?.*)?$/, (route) => route.fulfill({ json: ok([]) }))
  await context.route('**/api/v1/dashboard/overview', (route) =>
    route.fulfill({ json: ok(EMPTY_DASHBOARD) }),
  )

  await context.route('**/api/v1/auth/csrf', (route) => route.fulfill({
    json: ok({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' }),
  }))

  await context.route('**/api/v1/auth/refresh', async (route) => {
    if (probe.phase === 'boot') {
      await route.fulfill({ json: ok({ accessToken: 'boot-token', expiresIn: 900, user: USER }) })
      return
    }
    probe.refreshCalls += 1
    const call = probe.refreshCalls
    // 拉长首个刷新窗口，确保另一页签的 401 落在同一次轮换期间。
    await new Promise((resolve) => setTimeout(resolve, 200))
    if (call > 1) {
      await route.fulfill({ status: 401, json: fail('AUTH_REFRESH_INVALID') })
      return
    }
    await route.fulfill({ json: ok({ accessToken: 'fresh-token', expiresIn: 900, user: USER }) })
  })

  await context.route('**/api/v1/users/me', async (route) => {
    if (route.request().headers().authorization === 'Bearer fresh-token') {
      probe.meCallsWithFreshToken += 1
      await route.fulfill({ json: ok(USER) })
      return
    }
    await route.fulfill({ status: 401, json: fail('AUTH_ACCESS_EXPIRED') })
  })

  return probe
}

async function bootAuthenticatedPage(page: Page) {
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'xyzw-helper-v2 控制台' })).toBeVisible()
}

test('双页签并发 401 只触发一次 refresh，两页签均恢复', async ({ context }) => {
  const probe = await installMockBackend(context)
  const pageA = await context.newPage()
  await bootAuthenticatedPage(pageA)
  const pageB = await context.newPage()
  await bootAuthenticatedPage(pageB)

  probe.phase = 'concurrent'
  probe.refreshCalls = 0
  probe.meCallsWithFreshToken = 0

  const trigger = (page: Page) => page.evaluate(async () => {
    // Vite 开发服务器下与页面应用共享同一模块实例，可直接复用应用内的 axios 拦截器。
    const requestPath = '/src/utils/request.ts'
    const requestModule = await import(requestPath)
    const response = await requestModule.http.get('/users/me')
    return response.data
  })

  const [resultA, resultB] = await Promise.all([trigger(pageA), trigger(pageB)])

  expect(resultA.code).toBe('OK')
  expect(resultB.code).toBe('OK')
  expect(probe.refreshCalls).toBe(1)
  expect(probe.meCallsWithFreshToken).toBe(2)
  await expect(pageA.getByRole('heading', { name: 'xyzw-helper-v2 控制台' })).toBeVisible()
  await expect(pageB.getByRole('heading', { name: 'xyzw-helper-v2 控制台' })).toBeVisible()

  // 红线：平台 Token 只在内存，不落 localStorage/sessionStorage。
  for (const page of [pageA, pageB]) {
    const persisted = await page.evaluate(() => JSON.stringify(localStorage) + JSON.stringify(sessionStorage))
    expect(persisted).not.toContain('fresh-token')
    expect(persisted).not.toContain('boot-token')
  }
})
