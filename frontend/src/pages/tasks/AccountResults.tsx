import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Select, Tag } from 'antd'
import { Link } from 'react-router'
import { gameTokensApi } from '../../api/gameTokens'
import { queryKeys } from '../../api/queryKeys'
import type { TaskRunStep } from '../../api/tasks'
import { findGameTaskPreset } from '../../utils/taskHelpers'

const labels: Record<string, [string, string]> = {
  SUCCEEDED: ['已完成', 'success'], SKIPPED: ['已跳过', 'default'],
  FAILED: ['失败', 'error'], UNKNOWN: ['结果待核实', 'warning'],
  NOT_RUN: ['未执行', 'default'], CANCELED: ['已中止', 'default'],
}

const torchNames: Record<number, string> = {
  1008: '木材火把',
  1009: '青铜火把',
  1010: '咸神火把',
}

interface AccountCheckpointRow {
  tokenId: string
  status: string
  metrics?: Record<string, number>
}

function accountRows(steps: TaskRunStep[]) {
  return steps.flatMap(step => {
    const data = step.checkpoint as { action?: string; accounts?: AccountCheckpointRow[] } | undefined
    if (!data?.action || !Array.isArray(data.accounts)) return []
    const action = data.action
    const name = findGameTaskPreset(action)?.label ?? step.name ?? action
    return data.accounts.map(row => ({ ...row, name, action, step: step.stepNo }))
  })
}

function formatMetricsSummary(action: string, status: string, metrics?: Record<string, number>) {
  if (!metrics) return ''
  if (action === 'push_levels') {
    const level = typeof metrics.currLevel === 'number' && metrics.currLevel > 0 ? `关卡 ${metrics.currLevel}` : '关卡 未返回'
    const cleared = typeof metrics.clearedLevels === 'number'
      ? `已推 ${metrics.clearedLevels}${typeof metrics.maxLevels === 'number' ? '/' + metrics.maxLevels : ''}`
      : ''
    const fails = typeof metrics.consecutiveFailures === 'number'
      ? `连败 ${metrics.consecutiveFailures}${typeof metrics.maxRetries === 'number' ? '/' + metrics.maxRetries : ''}`
      : ''
    const remain = typeof metrics.battleTimeSec === 'number' && metrics.battleTimeSec > 0
      ? `本关预计 ${metrics.battleTimeSec}s`
      : '预计时长 未返回'
    return [level, cleared, fails, remain].filter(Boolean).join(' · ')
  }
  if (action === 'use_torch') {
    const item = typeof metrics.torchItemId === 'number' ? (torchNames[metrics.torchItemId] ?? `火把(${metrics.torchItemId})`) : '火把'
    if (status === 'SKIPPED' || metrics.torchQuantity === 0) return `${item}：未消耗`
    if (typeof metrics.torchQuantity === 'number' && metrics.torchQuantity > 0) {
      return `${item}：已消耗 × ${metrics.torchQuantity}`
    }
    return ''
  }
  return ''
}

export function AccountResults({ steps, compact = false }: { steps: TaskRunStep[]; compact?: boolean }) {
  const rows = accountRows(steps)
  const [accountFilter, setAccountFilter] = useState('')
  const tokens = useQuery({ queryKey: queryKeys.tokens, queryFn: gameTokensApi.list, enabled: rows.length > 0 })
  if (!rows.length) return null
  const names = new Map(tokens.data?.map(t => [t.id, t.accountName]))
  const activeTokenIds = new Set((tokens.data ?? []).filter(t => t.status === 'ACTIVE').map(t => t.id))
  const uniqueTokenIds = Array.from(new Set(rows.map(r => r.tokenId)))
  const visibleRows = accountFilter ? rows.filter(r => r.tokenId === accountFilter) : rows
  const errors = rows.filter(r => r.status === 'FAILED' || r.status === 'UNKNOWN').length
  return (
    <details style={{ width: '100%', fontSize: 13 }} open={compact ? undefined : true}>
      <summary style={{ cursor: 'pointer' }}>分账号结果 · {rows.length} 条{errors ? ' · 异常 ' + errors : ''}</summary>
      {uniqueTokenIds.length > 1 && (
        <div style={{ paddingTop: 6 }}>
          <Select
            size="small"
            aria-label="按账号筛选结果"
            value={accountFilter}
            onChange={setAccountFilter}
            style={{ width: '100%', maxWidth: 220 }}
            options={[
              { value: '', label: `全部账号（${uniqueTokenIds.length}）` },
              ...uniqueTokenIds.map(id => ({ value: id, label: names.get(id) || id.slice(0, 8) })),
            ]}
          />
        </div>
      )}
      <div style={{ maxHeight: compact ? 156 : 360, overflow: 'auto', paddingTop: 6 }}>
        {visibleRows.map(row => {
          const [label, color] = labels[row.status] ?? [row.status, 'default']
          const summary = formatMetricsSummary(row.action, row.status, row.metrics)
          const params = new URLSearchParams({ account: row.tokenId, kind: row.action })
          const canReconfigure = !compact && row.status === 'FAILED'
            && activeTokenIds.has(row.tokenId) && !!findGameTaskPreset(row.action)
          return <div key={row.step + ':' + row.tokenId} style={{
            display: 'flex', flexDirection: 'column', gap: 2, padding: '6px 0',
            borderBottom: '1px solid var(--color-border)', overflowWrap: 'anywhere',
          }}>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 6, alignItems: 'center' }}>
              <strong>{names.get(row.tokenId) || row.tokenId.slice(0, 8)}</strong>
              <span style={{ flex: 1 }}>{row.name}</span>
              <Tag color={color}>{label}</Tag>
              {canReconfigure &&
                <Link to={'/tasks/batch?' + params} title="只预选失败账号与功能，请重新核对参数和游戏进度">重新配置（请重新核对）</Link>}
            </div>
            {summary && <small style={{ color: 'var(--color-text-secondary)' }}>{summary}</small>}
            {!compact && row.status === 'UNKNOWN' &&
              <small style={{ color: 'var(--color-text-secondary)' }}>结果未知，请先核对游戏内状态后再决定是否重新执行，系统不自动重放。</small>}
            {!compact && row.status === 'FAILED' && !activeTokenIds.has(row.tokenId) &&
              <small style={{ color: 'var(--color-text-secondary)' }}>该账号已删除或失效，无法重新配置。</small>}
          </div>
        })}
      </div>
    </details>
  )
}
