import { describe, expect, it } from 'vitest'
import { describeRunLogMode } from './useRunLogs'

describe('describeRunLogMode', () => {
  it('maps all log transport modes to expected labels and indicator styles', () => {
    expect(describeRunLogMode('stream')).toEqual({
      label: '实时 SSE',
      color: 'success',
      spinning: false,
    })
    expect(describeRunLogMode('poll')).toEqual({
      label: '轮询降级（2 秒）',
      color: 'warning',
      spinning: true,
    })
    expect(describeRunLogMode('connecting')).toEqual({
      label: '连接中',
      color: 'processing',
      spinning: true,
    })
    expect(describeRunLogMode('hidden')).toEqual({
      label: '已暂停',
      color: 'default',
      spinning: false,
    })
    expect(describeRunLogMode('none')).toEqual({
      label: '未连接',
      color: 'default',
      spinning: false,
    })
  })
})
