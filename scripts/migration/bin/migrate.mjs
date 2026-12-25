#!/usr/bin/env node
import readline from 'node:readline/promises';
import { runMigration } from '../lib/migrate.mjs';

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (!arg.startsWith('--')) {
      continue;
    }
    const key = arg.slice(2);
    if (key === 'yes') {
      args.yes = true;
    } else {
      args[key] = argv[i + 1];
      i += 1;
    }
  }
  return args;
}

const args = parseArgs(process.argv.slice(2));
const accessToken = process.env.XYZW_ACCESS_TOKEN;
if (!args.snapshot || !args['base-url'] || !accessToken) {
  console.error('Usage: XYZW_ACCESS_TOKEN=... node bin/migrate.mjs --snapshot <file> '
    + '--base-url <url> [--out <report.json>] [--yes] [--verify-samples 3]');
  process.exit(2);
}

let confirm;
if (args.yes) {
  confirm = async () => true;
} else if (process.stdin.isTTY && process.stdout.isTTY) {
  confirm = async (summary) => {
    const rl = readline.createInterface({ input: process.stdin, output: process.stdout });
    try {
      for (const [index, plan] of summary.schedules.entries()) {
        const status = plan.reason ?? '创建时暂停';
        const steps = plan.steps?.map(step => step.name + JSON.stringify(step.params)).join(' → ') ?? '';
        const time = plan.next?.map(t => new Date(t).toLocaleString('zh-CN', { timeZone: plan.zone })).join('、') ?? '';
        console.log(`计划 #${index + 1} · ${status} · ${plan.targetCount ?? 0} 个账号 · ${steps} · ${plan.zone ?? ''} ${time}`);
      }
      const answer = await rl.question(
        `待导入 ${summary.ready} 条，服务端判重 ${summary.duplicate} 条，跳过 ${summary.skipped} 条，失败 ${summary.failed} 条。确认写入？[y/N] `,
      );
      return /^y(es)?$/i.test(answer.trim());
    } finally {
      rl.close();
    }
  };
} else {
  confirm = async () => false;
}

const outPath = args.out ?? 'migration-report.json';
try {
  const { report } = await runMigration({
    snapshotPath: args.snapshot,
    baseUrl: args['base-url'],
    accessToken,
    confirm,
    verifySamples: args['verify-samples'] === undefined ? 3 : Number(args['verify-samples']),
    reportPath: outPath,
  });
  const failures = Object.values(report.counts)
    .reduce((sum, section) => sum + (section.failed ?? 0), 0);
  console.log(JSON.stringify({
    cancelled: report.cancelled,
    counts: report.counts,
    verification: report.verification,
    report: outPath,
  }, null, 2));
  if (report.cancelled) {
    process.exitCode = 3;
  } else if (failures > 0 || report.verification.mismatched > 0 || report.verification.failed > 0) {
    process.exitCode = 1;
  }
} catch (error) {
  console.error(`Migration failed: ${error && error.message ? error.message : 'unknown error'}`);
  process.exitCode = 1;
}
