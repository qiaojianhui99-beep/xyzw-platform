import { expect, test, type BrowserContext } from '@playwright/test'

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

interface MockToken {
  id: string
  platform: string
  accountName: string
  maskedHint: string
  status: string
  lastUsedAt: string | null
}

async function installTokenVaultMock(context: BrowserContext, initialTokens: MockToken[] = []) {
  const tokens: MockToken[] = [...initialTokens]
  const groups: Array<{ id: string; name: string; tokenIds: string[] }> = []
  let pollStep = 0
  const sessionId = '11111111-1111-1111-1111-111111111111'
  const rawSecret = 'SECRET-CREDENTIAL-DO-NOT-PERSIST'

  await context.route('**/api/v1/auth/csrf', (route) =>
    route.fulfill({ json: ok({ headerName: 'X-XSRF-TOKEN', cookieName: 'XSRF-TOKEN' }) }),
  )
  await context.route('**/api/v1/auth/refresh', (route) =>
    route.fulfill({ json: ok({ accessToken: 'e2e-access-token', expiresIn: 900, user: USER }) }),
  )
  await context.route('**/api/v1/task-runs/batch**', (route) =>
    route.fulfill({ json: ok({ records: [], total: 0 }) }),
  )
  await context.route(/\/api\/v1\/task-templates(\?.*)?$/, (route) => route.fulfill({ json: ok([]) }))
  await context.route(/\/api\/v1\/scheduled-tasks(\?.*)?$/, (route) => route.fulfill({ json: ok([]) }))
  await context.route('**/api/v1/dashboard/overview', (route) =>
    route.fulfill({ json: ok(EMPTY_DASHBOARD) }),
  )

  await context.route('**/api/v1/game-tokens', async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({ json: ok(tokens) })
      return
    }
    await route.continue()
  })

  await context.route('**/api/v1/game-tokens/groups', async (route) => {
    if (route.request().method() === 'GET') {
      await route.fulfill({ json: ok(groups) })
      return
    }
    if (route.request().method() === 'POST') {
      const body = route.request().postDataJSON() as { name: string }
      const g = { id: '22222222-2222-2222-2222-222222222222', name: body.name, tokenIds: [] }
      groups.push(g)
      await route.fulfill({ json: ok(g) })
      return
    }
    await route.continue()
  })

  await context.route('**/api/v1/game-tokens/groups/*/members', async (route) => {
    const body = route.request().postDataJSON() as { tokenId: string }
    const g = groups[0]
    if (g && !g.tokenIds.includes(body.tokenId)) {
      g.tokenIds.push(body.tokenId)
    }
    await route.fulfill({ json: ok(null) })
  })

  await context.route('**/api/v1/game-tokens/wechat-qr/sessions', async (route) => {
    if (route.request().method() === 'POST') {
      pollStep = 0
      await route.fulfill({
        json: ok({
          sessionId,
          status: 'PENDING',
          qrImageDataUrl:
            'data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHdpZHRoPSIxMDAiIGhlaWdodD0iMTAwIj48cmVjdCB3aWR0aD0iMTAwIiBoZWlnaHQ9IjEwMCIgZmlsbD0iIzJiNTRkNCIvPjwvc3ZnPg==',
          expiresInSeconds: 120,
          nickname: null,
          roles: [],
        }),
      })
      return
    }
    await route.continue()
  })

  await context.route(`**/api/v1/game-tokens/wechat-qr/sessions/${sessionId}`, async (route) => {
    if (route.request().method() === 'DELETE') {
      await route.fulfill({ json: ok(null) })
      return
    }
    pollStep += 1
    if (pollStep === 1) {
      await route.fulfill({
        json: ok({
          sessionId,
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
          ],
        }),
      })
      return
    }
    await route.fulfill({
      json: ok({
        sessionId,
        status: 'CONFIRMED',
        qrImageDataUrl: null,
        expiresInSeconds: 295,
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
        ],
      }),
    })
  })

  await context.route(`**/api/v1/game-tokens/wechat-qr/sessions/${sessionId}/confirm`, async (route) => {
    const body = route.request().postDataJSON() as {
      targetTokenId?: string
      selections: Array<{ roleId: string; serverId: number; accountName: string }>
    }
    if (body.targetTokenId) {
      const renewed = tokens.find((token) => token.id === body.targetTokenId)
      if (renewed) {
        renewed.status = 'ACTIVE'
        renewed.maskedHint = 'REN****VED'
      }
      await route.fulfill({ json: ok(renewed ? [renewed] : []) })
      return
    }
    const created: MockToken[] = body.selections.map((sel, idx) => ({
      id: `33333333-3333-3333-3333-33333333333${idx}`,
      platform: 'wechat',
      accountName: sel.accountName,
      maskedHint: 'SEC****IST',
      status: 'ACTIVE',
      lastUsedAt: null,
    }))
    tokens.push(...created)
    await route.fulfill({ json: ok(created) })
  })

  await context.route('**/api/v1/game-tokens/*/reveal', async (route) => {
    await route.fulfill({
      json: ok({
        id: tokens[0]?.id,
        platform: 'wechat',
        accountName: tokens[0]?.accountName,
        credential: rawSecret,
      }),
    })
  })

  await context.route('**/api/v1/game-tokens/*', async (route) => {
    if (route.request().method() === 'DELETE') {
      tokens.length = 0
      for (const g of groups) g.tokenIds = []
      await route.fulfill({ json: ok(null) })
      return
    }
    await route.fallback()
  })

  return { rawSecret }
}

test('控制台主布局、深色主题与微信扫码导入/分组/揭示/删除全流程', async ({ context }) => {
  const { rawSecret } = await installTokenVaultMock(context)
  const page = await context.newPage()

  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'xyzw-helper-v2 控制台' })).toBeVisible()

  // 切换深色主题
  await page.getByRole('button', { name: '切换深色主题' }).click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')

  // 点击“微信扫码添加账号”跳转 /tokens 并自动弹出微信扫码弹窗
  await page.getByRole('button', { name: /微信扫码添加账号/ }).first().click()
  await expect(page).toHaveURL(/\/tokens/)
  await expect(page.getByText('微信扫码添加游戏账号')).toBeVisible()

  // 等待轮询进入 CONFIRMED 状态展示角色并确认加密入库
  await expect(page.getByText(/扫码成功/)).toBeVisible({ timeout: 10_000 })
  await expect(page.getByText('咸鱼大侠', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: /确认加密入库/ }).click()

  // 掩码列表展示新账号且无明文
  await expect(page.getByText('咸鱼大侠-1-role-101', { exact: true })).toBeVisible()
  await expect(page.getByText('SEC****IST', { exact: true })).toBeVisible()
  await expect(page.getByText(rawSecret)).toHaveCount(0)

  // 分组管理：新建分组并绑定成员
  await page.getByRole('button', { name: /分组管理/ }).click()
  await page.getByPlaceholder(/输入新分组名称/).fill('主力号')
  await page.getByRole('button', { name: /新建分组/ }).click()
  await expect(page.locator('.ant-drawer').getByText('主力号', { exact: true })).toBeVisible()
  const memberCheckbox = page.locator('.ant-drawer').getByRole('checkbox').first()
  await memberCheckbox.click()
  await expect(memberCheckbox).toBeChecked()
  await page.locator('.ant-drawer-close').click()

  // 受限查看明文：二次确认后展示，关闭后再清空
  await page.getByRole('button', { name: '查看 咸鱼大侠-1-role-101 明文' }).click()
  await page.getByRole('button', { name: /确认查看/ }).click()
  await expect(page.locator('textarea:not([aria-hidden="true"])')).toHaveValue(rawSecret)
  await page.getByRole('button', { name: '关闭并清除内存' }).click()

  // 软删账号后回到空态（唯一主入口仍为微信扫码）
  await page.getByRole('button', { name: '删除 咸鱼大侠-1-role-101' }).click()
  await page.getByRole('button', { name: '确认删除' }).click()
  await expect(page.getByText(/尚未添加游戏账号/)).toBeVisible()

  // 校验浏览器存储零凭据与零平台 Token 泄露
  const persisted = await page.evaluate(() => JSON.stringify(localStorage) + JSON.stringify(sessionStorage))
  expect(persisted).not.toContain(rawSecret)
  expect(persisted).not.toContain('e2e-access-token')
})


test('过期 Token 通过同一微信扫码弹窗原地续期并保留账号摘要', async ({ context }) => {
  const expiredToken: MockToken = {
    id: '44444444-4444-4444-4444-444444444444',
    platform: 'wechat',
    accountName: '过期测试号',
    maskedHint: 'EXP****RED',
    status: 'EXPIRED',
    lastUsedAt: '2026-12-19T08:00:00Z',
  }
  await installTokenVaultMock(context, [expiredToken])
  const page = await context.newPage()
  await page.goto('/tokens')

  await expect(page.getByText('过期测试号', { exact: true })).toBeVisible()
  await expect(page.getByText('已过期', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: /微信扫码续期/ }).first().click()
  await expect(page.getByText('微信扫码续期', { exact: true }).first()).toBeVisible()

  await expect(page.getByText(/扫码成功/)).toBeVisible({ timeout: 10_000 })
  await expect(page.getByText('咸鱼大侠', { exact: true })).toBeVisible()
  await page.getByText('咸鱼大侠', { exact: true }).click()
  await expect(page.getByRole('button', { name: '确认续期' })).toBeEnabled()
  await page.getByRole('button', { name: '确认续期' }).click()

  await expect(page.getByText('微信扫码续期完成')).toBeVisible()
  await expect(page.getByText('过期测试号', { exact: true })).toBeVisible()
  await expect(page.getByText('活跃', { exact: true })).toBeVisible()
  await expect(page.getByText('REN****VED', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: /微信扫码续期/ })).toHaveCount(0)
})
