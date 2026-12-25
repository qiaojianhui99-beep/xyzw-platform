import { App, Button, Input, Modal, Select, Alert } from 'antd'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { queryKeys } from '../../api/queryKeys'
import { tasksApi } from '../../api/tasks'
import { apiErrorMessage } from '../../utils/request'
import { readBatchTemplate, toBatchTemplate, type Selection } from '../../utils/batchSelection'

export function BatchTemplates({ selection, locked, load }: {
  selection: Selection
  locked: boolean
  load: (selection: Selection) => void
}) {
  const client = useQueryClient()
  const { message } = App.useApp()
  const [mode, setMode] = useState<'save' | 'load'>()
  const [name, setName] = useState('')
  const [id, setId] = useState<string>()
  const templates = useQuery({
    queryKey: queryKeys.taskTemplates,
    queryFn: () => tasksApi.listTemplates(),
    enabled: mode === 'load',
  })
  const save = useMutation({
    mutationFn: tasksApi.createTemplate,
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: queryKeys.taskTemplates })
      setMode(undefined)
      message.success('已保存为任务模板')
    },
    onError: error => message.error(apiErrorMessage(error)),
  })
  const current = templates.data?.find(t => t.id === id)
  let pending: Selection | undefined
  let error = ''
  try {
    if (mode === 'load' && current) pending = readBatchTemplate(current.kind, current.config)
    if (mode === 'save') toBatchTemplate(selection)
  } catch (e) {
    error = e instanceof Error ? e.message : '模板配置无效'
  }
  return <>
    <Button size="small" disabled={locked} onClick={() => { setId(undefined); setMode('load') }}>载入模板</Button>
    <Button size="small" disabled={locked || !selection.features.length}
      onClick={() => { setName(''); setMode('save') }}>保存为模板</Button>
    <Modal title={mode === 'save' ? '保存为任务模板' : '载入任务模板'} open={!!mode}
      onCancel={() => !save.isPending && setMode(undefined)} confirmLoading={save.isPending}
      okText={mode === 'save' ? '保存模板' : '替换已选功能'}
      okButtonProps={{ disabled: locked || !!error || (mode === 'save' ? !name.trim() : !pending || templates.isError) }}
      onOk={() => {
        if (mode === 'save') save.mutate({ name: name.trim(), ...toBatchTemplate(selection) })
        if (mode === 'load' && pending) { load(pending); setMode(undefined) }
      }}>
      {mode === 'save' ? <>
        <Input value={name} onChange={e => setName(e.target.value)} maxLength={128} placeholder="输入模板名称" />
        <p>保存功能、参数和执行顺序，不包含账号，也不会创建定时计划。</p>
      </> : <>
        <Select style={{ width: '100%' }} placeholder="选择任务模板" loading={templates.isFetching}
          value={id} onChange={setId} notFoundContent="暂无任务模板"
          options={templates.data?.map(t => ({ label: t.name, value: t.id }))} />
        <p>替换当前选择的功能及参数，保留已选账号。载入后不会自动执行。</p>
        {templates.isError && <Alert type="error" title={apiErrorMessage(templates.error)} />}
      </>}
      {error ? <Alert type="warning" title={error} /> :
        <p>{(mode === 'save' ? selection : pending)?.features.map(p => p.label).join(' → ')}</p>}
    </Modal>
  </>
}
