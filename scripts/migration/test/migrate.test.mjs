import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { randomUUID } from 'node:crypto';
import { runMigration } from '../lib/migrate.mjs';

function readBody(req) {
  return new Promise((resolve) => {
    let data = '';
    req.on('data', (chunk) => { data += chunk; });
    req.on('end', () => {
      try {
        resolve(data ? JSON.parse(data) : {});
      } catch {
        resolve({});
      }
    });
  });
}

function send(res, status, body) {
  res.writeHead(status, { 'content-type': 'application/json' });
  res.end(JSON.stringify(body));
}

const ok = (data) => ({ code: 'OK', message: '成功', data, requestId: 'test' });
const fail = (code) => ({ code, message: code, data: null, requestId: 'test' });
const mask = (value) => (value.length <= 6 ? '****' : `${value.slice(0, 3)}****${value.slice(-3)}`);

async function startFakeBackend() {
  const state = {
    tokens: new Map(),
    tokenByCredential: new Map(),
    templates: [],
    tasks: new Map(),
    storage: new Map(),
    requests: [],
  };
  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url, 'http://localhost');
    const body = await readBody(req);
    state.requests.push({ method: req.method, path: url.pathname, body });
    if (req.headers.authorization !== 'Bearer test-access-token') {
      return send(res, 401, fail('AUTH_UNAUTHENTICATED'));
    }
    if (req.method === 'POST' && url.pathname === '/api/v1/game-tokens/import/preview') {
      const seen = new Set(state.tokenByCredential.keys());
      const items = body.entries.map((entry, index) => {
        const duplicate = seen.has(entry.credential);
        seen.add(entry.credential);
        return {
          index, platform: entry.platform, accountName: entry.accountName,
          maskedHint: mask(entry.credential), duplicate,
        };
      });
      return send(res, 200, ok({ total: items.length, items }));
    }
    if (req.method === 'POST' && url.pathname === '/api/v1/game-tokens/import/confirm') {
      const out = [];
      for (const entry of body.entries) {
        if (state.tokenByCredential.has(entry.credential)) {
          return send(res, 409, fail('TOKEN_DUPLICATE'));
        }
        const id = randomUUID();
        state.tokens.set(id, { ...entry });
        state.tokenByCredential.set(entry.credential, id);
        out.push({
          id, platform: entry.platform, accountName: entry.accountName,
          maskedHint: mask(entry.credential), status: 'ACTIVE', lastUsedAt: null,
        });
      }
      return send(res, 200, ok(out));
    }
    let match = url.pathname.match(/^\/api\/v1\/game-tokens\/([^/]+)\/reveal$/);
    if (req.method === 'POST' && match) {
      const token = state.tokens.get(match[1]);
      if (!token) {
        return send(res, 404, fail('TOKEN_NOT_FOUND'));
      }
      return send(res, 200, ok({
        id: match[1], platform: token.platform, accountName: token.accountName,
        credential: token.credential,
      }));
    }
    if (req.method === 'GET' && url.pathname === '/api/v1/task-templates') {
      return send(res, 200, ok(state.templates));
    }
    if (req.method === 'POST' && url.pathname === '/api/v1/task-templates') {
      const template = { id: randomUUID(), ...body };
      state.templates.push(template);
      return send(res, 200, ok(template));
    }
    if (req.method === 'POST' && url.pathname === '/api/v1/scheduled-tasks') {
      const id = randomUUID();
      state.tasks.set(id, { id, ...body, status: 'ENABLED' });
      return send(res, 200, ok(state.tasks.get(id)));
    }
    match = url.pathname.match(/^\/api\/v1\/scheduled-tasks\/([^/]+)\/pause$/);
    if (req.method === 'POST' && match) {
      const task = state.tasks.get(match[1]);
      if (!task) {
        return send(res, 404, fail('SCHEDULED_TASK_NOT_FOUND'));
      }
      task.status = 'PAUSED';
      return send(res, 200, ok(task));
    }
    match = url.pathname.match(/^\/api\/v1\/user-storage\/(.+)$/);
    if (req.method === 'PUT' && match) {
      const key = decodeURIComponent(match[1]);
      if (req.headers['if-match'] === undefined) {
        return send(res, 400, fail('BAD_REQUEST'));
      }
      if (state.storage.has(key)) {
        return send(res, 409, {
          code: 'STORAGE_VERSION_CONFLICT', message: 'conflict',
          data: { key, value: null, version: 1, updatedAt: null }, requestId: 'test',
        });
      }
      state.storage.set(key, body.value);
      return send(res, 200, ok({
        key, value: body.value, version: 1, updatedAt: new Date().toISOString(),
      }));
    }
    return send(res, 404, fail('NOT_FOUND'));
  });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  return {
    state,
    baseUrl: `http://127.0.0.1:${server.address().port}`,
    close: () => new Promise((resolve) => server.close(resolve)),
  };
}

function snapshot() {
  return {
    version: 1,
    tokens: [
      { id: 'old-t1', name: 'acct-one', token: 'token-secret-aaa', platform: 'wechat' },
      { id: 'old-t2', name: 'acct-two', token: 'token-secret-aaa', platform: 'wechat' },
      { id: 'old-t3', name: 'acct-three' },
    ],
    templates: [{ id: 'old-tpl', name: 'daily', kind: 'sign_in', config: { hour: 8 } }],
    scheduledTasks: [{
      id: 'old-task', name: 'nightly', cronExpr: '0 0 12 * * *',
      selectedTokens: ['old-t1'], selectedTasks: ['sign_in'], enabled: false,
    }],
    userStorage: [
      { key: 'theme', value: '{"mode":"dark"}' },
      { key: 'game-token-main', value: 'should-not-upload' },
      { key: 'notes', value: 'plain string' },
    ],
    logs: [{ id: 'l1' }, { id: 'l2' }],
  };
}

test('migration previews, confirms once, reconciles counts and never leaks secrets', async () => {
  const backend = await startFakeBackend();
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'xyzw-migration-'));
  const reportPath = path.join(dir, 'report.json');
  try {
    const confirmCalls = [];
    const { report, reportText } = await runMigration({
      snapshot: snapshot(),
      baseUrl: backend.baseUrl,
      accessToken: 'test-access-token',
      confirm: async (summary) => {
        confirmCalls.push(summary);
        return true;
      },
      verifySamples: 1,
      reportPath,
    });

    assert.equal(confirmCalls.length, 1);
    assert.equal(confirmCalls[0].ready, 1);
    assert.equal(confirmCalls[0].duplicate, 1);
    assert.equal(confirmCalls[0].skipped, 1);

    assert.deepEqual(report.counts.tokens, {
      old: 3, imported: 1, duplicate: 1, skipped: 1, failed: 0,
    });
    assert.equal(report.counts.templates.created, 1);
    assert.equal(report.counts.scheduledTasks.migrated, 1);
    assert.equal(report.counts.scheduledTasks.newTasksCreated, 1);
    assert.equal(report.counts.userStorage.migrated, 2);
    assert.equal(report.counts.userStorage.skipped, 1);
    assert.equal(report.counts.logs.skipped, 2);
    assert.equal(report.verification.matched, 1);
    assert.equal(report.verification.mismatched, 0);

    const confirmRequests = backend.state.requests
      .filter((request) => request.path === '/api/v1/game-tokens/import/confirm');
    assert.equal(confirmRequests.length, 1);
    assert.equal(confirmRequests[0].body.entries.length, 1);
    assert.equal(confirmRequests[0].body.entries[0].credential, 'token-secret-aaa');

    assert.equal(backend.state.tasks.size, 1);
    assert.equal([...backend.state.tasks.values()][0].status, 'PAUSED');
    assert.equal(backend.state.storage.get('theme').mode, 'dark');
    assert.equal(backend.state.storage.get('notes'), 'plain string');
    assert.equal(backend.state.storage.has('game-token-main'), false);

    assert.equal(report.secretScan.leaks, 0);
    for (const secret of ['token-secret-aaa', 'test-access-token', 'should-not-upload']) {
      assert.equal(reportText.includes(secret), false);
    }
    assert.equal(report.entries.tokens.find((entry) => entry.oldId === 'old-t1')
      .maskedHint, 'tok****aaa');
    const onDisk = await fs.readFile(reportPath, 'utf8');
    assert.equal(onDisk.includes('token-secret-aaa'), false);
  } finally {
    await backend.close();
    await fs.rm(dir, { recursive: true, force: true });
  }
});

test('declining confirmation performs no confirm or other mutating calls', async () => {
  const backend = await startFakeBackend();
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'xyzw-migration-'));
  const reportPath = path.join(dir, 'report.json');
  try {
    const { report } = await runMigration({
      snapshot: snapshot(),
      baseUrl: backend.baseUrl,
      accessToken: 'test-access-token',
      confirm: async () => false,
      reportPath,
    });
    assert.equal(report.cancelled, true);
    assert.equal(report.counts.tokens.imported, 0);
    assert.equal(report.counts.tokens.skipped, 2);
    assert.equal(report.counts.tokens.duplicate, 1);
    assert.equal(backend.state.requests.some((request) =>
      request.path === '/api/v1/game-tokens/import/confirm'), false);
    assert.equal(backend.state.requests.some((request) => request.method !== 'GET'
      && request.path !== '/api/v1/game-tokens/import/preview'), false);
    assert.equal(await fs.readFile(reportPath, 'utf8').then((text) => text.includes('token-secret-aaa')), false);
  } finally {
    await backend.close();
    await fs.rm(dir, { recursive: true, force: true });
  }
});
