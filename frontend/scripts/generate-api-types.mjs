import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import os from 'node:os'
import path from 'node:path'

// openapi-typescript 7.x 的 peer 依赖为 TypeScript 5.x；项目自身使用 TypeScript 7，
// 直接在 frontend 目录执行会解析到不兼容的本地 TS。因此在临时目录用 npx 固定版本组合执行。
const here = path.dirname(fileURLToPath(import.meta.url))
const input = path.resolve(here, '../../docs/api/openapi-v1.json')
const output = path.resolve(here, '../src/types/api.gen.ts')

const result = spawnSync(
  'npx',
  ['-y', '-p', 'typescript@5.9.3', '-p', 'openapi-typescript@7.13.0',
    'openapi-typescript', input, '-o', output],
  { cwd: os.tmpdir(), stdio: 'inherit', shell: process.platform === 'win32' },
)
process.exit(result.status ?? 1)
