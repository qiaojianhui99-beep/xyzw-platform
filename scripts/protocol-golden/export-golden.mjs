#!/usr/bin/env node
/**
 * 从旧仓库 xyzw-helper 导出 Phase 5 协议黄金样本（BON / lx / x / 命令注册表 / 响应解析）。
 *
 * 用法（Node 24）：
 *   node scripts/protocol-golden/export-golden.mjs <old-repo-root> <output-json>
 *
 * 说明：
 * - 不访问网络，只读取旧仓库 src/utils/bonProtocol.js、src/utils/xyzwWebSocket.js 与其 node_modules/lz4js；
 * - 固定 Math.random 与 Date.now，保证 lx / x 密文字节可复现；
 * - 输出写入 backend/game-protocol/src/test/resources/golden/golden-vectors.json。
 */
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { pathToFileURL } from 'node:url'

const oldRepo = path.resolve(process.argv[2] ?? '')
const output = path.resolve(process.argv[3] ?? '')
if (!oldRepo || !fs.existsSync(path.join(oldRepo, 'src/utils/bonProtocol.js'))) {
  console.error('usage: node export-golden.mjs <old-repo-root> <output-json>')
  process.exit(1)
}

const bonProtocolUrl = pathToFileURL(path.join(oldRepo, 'src/utils/bonProtocol.js')).href
const proto = await import(bonProtocolUrl)
const fixedTime = 1700000000000
Date.now = () => fixedTime

const hex = (bytes) => Buffer.from(bytes).toString('hex')
const u8 = (bytes) => {
  if (bytes instanceof Uint8Array) return bytes
  return new Uint8Array(bytes)
}
const randomSequence = (values) => {
  let i = 0
  Math.random = () => values[i++ % values.length]
}
const fixedRandom = (frac = 0.5) => randomSequence([frac])

/** 提取旧版 CommandRegistry/registerDefaultCommands 并在内存模块中执行（去掉浏览器依赖 import） */
function loadRegistry() {
  const src = fs.readFileSync(path.join(oldRepo, 'src/utils/xyzwWebSocket.js'), 'utf8')
  const start = src.indexOf('export class CommandRegistry')
  const end = src.indexOf('export class XyzwWebSocketClient')
  if (start < 0 || end < 0) throw new Error('CommandRegistry block not found')
  let block = src.slice(start, end)
  block = block.replace(/import \{[^}]*\} from "\.\/bonProtocol\.js";?/g, '')
  block = block.replaceAll('./bonProtocol.js', bonProtocolUrl)
  const tmpFile = path.join(os.tmpdir(), `xyzw-command-registry-${process.pid}.mjs`)
  const wrapper = `import { bon, g_utils } from ${JSON.stringify(bonProtocolUrl)};\n` +
    `const encoder = { bon, encode: g_utils.encode };\n` +
    block + '\n'
  fs.writeFileSync(tmpFile, wrapper, 'utf8')
  return import(pathToFileURL(tmpFile).href).finally(() => {
    try { fs.unlinkSync(tmpFile) } catch { /* ignore */ }
  })
}

const registryModule = await loadRegistry()
fixedRandom(0.5)
const registry = registryModule.registerDefaultCommands(
  new registryModule.CommandRegistry({ bon: proto.bon, encode: proto.g_utils.encode }, proto.getEnc('x')),
)

const bonVectors = []
function addBon(name, value) {
  bonVectors.push({ name, value, hex: hex(u8(proto.bon.encode(value, true))) })
}
addBon('empty-object', {})
addBon('scalars', { i: 42, neg: -7, zero: 0, yes: true, no: false, none: null, text: 'hello', empty: '' })
addBon('strings-backref-and-unicode', { a: 'repeat', b: 'repeat', c: '中文😀', d: ['repeat', '中文😀'] })
addBon('int64-and-double', { big: 1234567890123, smallDouble: 12.5, intDouble: 12.0, negBig: -9876543210 })
addBon('nested', { role: { id: 1001, server: 1000127, tags: ['a', 1, true, null] }, list: [1, [2, [3]]] })
addBon('prototype-skip-underscore', { keep: 1, _skip: 2, also: { x: 3, _y: 4 } })
bonVectors.push({ name: 'binary', kind: 'binary', base64: Buffer.from([0, 1, 2, 250, 255]).toString('base64'), hex: hex(u8(proto.bon.encode(new Uint8Array([0, 1, 2, 250, 255]), true))) })
bonVectors.push({ name: 'datetime', kind: 'datetime', millis: 1700000000000, hex: hex(u8(proto.bon.encode(new Date(1700000000000), true))) })

const lxVectors = [
  { name: 'login-serverlist', value: { cmd: 'login_serverlist', platform: 'hortor', platformExt: 'mix', code: 'wx_code_123' } },
  { name: 'login-authuser', value: { cmd: 'login_authuser', uid: 1234567890123, serverId: 1000127, token: 'repeat', extra: 'repeat' } },
  { name: 'long-payload', value: { cmd: 'echo', items: Array.from({ length: 64 }, (_, i) => ({ id: i, name: `名字-${i}`, ok: i % 2 === 0 })) } },
].map(({ name, value }) => {
  fixedRandom(0.5) // 2 + floor(0.5 * 248) = 126
  const cipher = u8(proto.encode(value, proto.getEnc('lx')))
  return { name, value, mask: 126, plainHex: hex(u8(proto.bon.encode(value, true))), hex: hex(cipher) }
})

const xVectors = []
function addXVectors(name, raw) {
  // 0.25 -> prefix 0x3fffffff (ff ff ff 3f); 0.5 -> mask 126
  randomSequence([0.25, 0.5])
  const cipher = u8(proto.encode(raw, proto.getEnc('x')))
  const body = raw.body
  xVectors.push({
    name,
    cmd: raw.cmd,
    ack: raw.ack,
    seq: raw.seq,
    time: raw.time,
    bodyKind: body instanceof Uint8Array ? 'bon' : 'object',
    bodyHex: body instanceof Uint8Array ? hex(body) : null,
    bodyJson: body instanceof Uint8Array ? null : body,
    prefixHex: 'ffffff3f',
    mask: 126,
    hex: hex(cipher),
  })
}

const sampleCommands = [
  ['heart_beat', {}],
  ['role_getroleinfo', {}],
  ['system_getdatabundlever', {}],
  ['system_buygold', {}],
  ['system_signinreward', {}],
  ['task_claimdailyreward', {}],
  ['mail_getlist', {}],
  ['item_openbox', { number: 3 }],
  ['arena_getareatarget', { refresh: true }],
  ['store_goodslist', {}],
  ['hero_recruit', { recruitNumber: 10 }],
  ['friend_batch', { friendId: 88 }],
  ['fight_startareaarena', { targetId: 9001, battleVersion: 'bv-1' }],
  ['fight_startpvp', { battleVersion: 'bv-2' }],
  ['fight_level', { level: 88, team: [1, 2, 3], flag: true, win: 1 }],
  ['bottlehelper_start', {}],
  ['artifact_lottery', {}],
  ['club_getdefenserecord', { targetId: 7 }],
  ['equipment_quench', { heroId: 5, part: 2, quenchId: 9, quenches: { 1: 2 }, seed: 123 }],
  ['activity_get', { actId: [1, 2] }],
  ['apex_vote', { round: 2, teamId: 'team-a' }],
]

const commandVectors = []
for (const [cmd, params] of sampleCommands) {
  const raw = registry.build(cmd, 3, 7, params)
  const body = raw.body
  const isBytes = body instanceof Uint8Array
  const entry = {
    cmd,
    ack: 3,
    seq: 7,
    time: raw.time,
    params,
    rawCmd: raw.cmd,
    bodyKind: isBytes ? 'bon' : 'object',
    bodyHex: isBytes ? hex(body) : null,
    bodyJson: isBytes ? null : body,
  }
  // 整条消息 BON 明文（按旧版 encodePacket 的对象字段顺序）
  entry.messagePlainHex = hex(u8(proto.bon.encode(raw, true)))
  // 确定性 x 密文
  randomSequence([0.25, 0.5])
  entry.xHex = hex(u8(proto.encode(raw, proto.getEnc('x'))))
  commandVectors.push(entry)
  if (cmd === 'system_getdatabundlever' || cmd === 'role_getroleinfo' || cmd === 'mail_getlist') {
    addXVectors(`command-${cmd}`, raw)
  }
}

// 全量命令注册表默认输出（验证命令名与默认 body 映射无遗漏）
const allCommands = []
for (const cmd of registry.commands.keys()) {
  const params = cmd === 'fight_startareaarena' ? { targetId: 0 } : {}
  const raw = registry.build(cmd, 0, 0, params)
  const body = raw.body
  allCommands.push({
    cmd,
    rawCmd: raw.cmd,
    bodyKind: body instanceof Uint8Array ? 'bon' : 'object',
    bodyHex: body instanceof Uint8Array ? hex(body) : null,
    bodyJson: body instanceof Uint8Array ? null : body,
  })
}

// 响应解析样本：外层 {cmd, ack, seq, code, time, body: BON}，用 x / lx 封装
const respBody = {
  role: { roleId: 1001, serverId: 1000127, name: '咸鱼一号', power: 98765 },
  items: [
    { id: 1, count: 10, name: 'repeat' },
    { id: 2, count: 0, name: 'repeat' },
  ],
  code: 0,
  ok: true,
}
function makeResp(name, cmd, channel) {
  const bodyBytes = u8(proto.bon.encode(respBody, true))
  const raw = { cmd, resp: 1, seq: 9, ack: 0, code: 0, time: fixedTime, body: bodyBytes }
  fixedRandom(0.5)
  const cipher = u8(proto.encode(raw, proto.getEnc(channel)))
  return {
    name,
    cmd,
    channel,
    bodyHex: hex(bodyBytes),
    bodyData: respBody,
    messageHex: hex(cipher),
  }
}
const responseVectors = [
  makeResp('role_getroleinfo-x', 'role_getroleinfo', 'x'),
  makeResp('mail_getlist-x', 'mail_getlist', 'x'),
  makeResp('role_getroleinfo-lx', 'role_getroleinfo', 'lx'),
]

const fixture = {
  generatedFrom: 'xyzw-helper/src/utils/bonProtocol.js + xyzwWebSocket.js (registerDefaultCommands)',
  fixedTime,
  bonVectors,
  lxVectors,
  xVectors,
  commandVectors,
  allCommands,
  responseVectors,
}

fs.mkdirSync(path.dirname(output), { recursive: true })
fs.writeFileSync(output, JSON.stringify(fixture, null, 2) + '\n', 'utf8')
console.log(`golden vectors written: ${output}`)
console.log(`bon=${bonVectors.length} lx=${lxVectors.length} x=${xVectors.length} commands=${commandVectors.length} allCommands=${allCommands.length} responses=${responseVectors.length}`)
