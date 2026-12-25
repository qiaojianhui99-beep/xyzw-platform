import { http, unwrap } from '../utils/request'
import type { components } from '../types/api.gen'

export type TaskTemplate = components['schemas']['TaskTemplateView']
export type TaskTemplatePayload = Omit<components['schemas']['TaskTemplateRequest'], 'config'> & {
  config?: Record<string, unknown>
}
export type ScheduledTask = components['schemas']['ScheduledTaskView']
export type ScheduledTaskPayload = components['schemas']['ScheduledTaskRequest'] & {
  startPaused?: boolean
}
export interface BatchRunPayload {
  requestId: string
  targetTokenIds: string[]
  actions: Array<{
    action: string
    params?: Record<string, unknown>
  }>
}
export type TaskRun = components['schemas']['TaskRunView']
export type TaskRunDetail = components['schemas']['TaskRunDetailView']
export type TaskRunStep = components['schemas']['TaskRunStepView']
export type TaskRunPage = components['schemas']['TaskRunPage']
export type TaskLog = components['schemas']['TaskLogView']

export const tasksApi = {
  // 任务模板
  listTemplates: async (includeDeleted = false): Promise<TaskTemplate[]> =>
    unwrap<TaskTemplate[]>(
      await http.get('/task-templates', {
        params: includeDeleted ? { includeDeleted: true } : undefined,
      }),
    ),

  createTemplate: async (payload: TaskTemplatePayload): Promise<TaskTemplate> =>
    unwrap<TaskTemplate>(await http.post('/task-templates', payload)),

  updateTemplate: async (id: string, payload: TaskTemplatePayload): Promise<TaskTemplate> =>
    unwrap<TaskTemplate>(await http.put(`/task-templates/${encodeURIComponent(id)}`, payload)),

  deleteTemplate: async (id: string): Promise<void> => {
    await http.delete(`/task-templates/${encodeURIComponent(id)}`)
  },

  // 计划任务
  cronZone: async (): Promise<string> => unwrap<string>(await http.get('/scheduled-tasks/cron-zone')),

  listScheduled: async (includeArchived = false): Promise<ScheduledTask[]> =>
    unwrap<ScheduledTask[]>(
      await http.get('/scheduled-tasks', {
        params: includeArchived ? { includeArchived: true } : undefined,
      }),
    ),

  createScheduled: async (payload: ScheduledTaskPayload): Promise<ScheduledTask> =>
    unwrap<ScheduledTask>(await http.post('/scheduled-tasks', payload)),

  updateScheduled: async (id: string, payload: ScheduledTaskPayload): Promise<ScheduledTask> =>
    unwrap<ScheduledTask>(await http.put(`/scheduled-tasks/${encodeURIComponent(id)}`, payload)),

  deleteScheduled: async (id: string): Promise<void> => {
    await http.delete(`/scheduled-tasks/${encodeURIComponent(id)}`)
  },

  pauseScheduled: async (id: string): Promise<ScheduledTask> =>
    unwrap<ScheduledTask>(await http.post(`/scheduled-tasks/${encodeURIComponent(id)}/pause`)),

  resumeScheduled: async (id: string): Promise<ScheduledTask> =>
    unwrap<ScheduledTask>(await http.post(`/scheduled-tasks/${encodeURIComponent(id)}/resume`)),

  createBatch: async (payload: BatchRunPayload): Promise<TaskRun> =>
    unwrap<TaskRun>(await http.post('/task-runs/batch', payload)),

  listBatches: async (page = 1, size = 20): Promise<TaskRunPage> =>
    unwrap<TaskRunPage>(await http.get('/task-runs/batch', { params: { page, size } })),

  // Run 与日志
  createRun: async (taskId: string, scheduledFor?: string): Promise<TaskRun> =>
    unwrap<TaskRun>(
      await http.post(
        `/scheduled-tasks/${encodeURIComponent(taskId)}/runs`,
        scheduledFor ? { scheduledFor } : {},
      ),
    ),

  listRuns: async (taskId: string, page = 1, size = 20): Promise<TaskRunPage> =>
    unwrap<TaskRunPage>(await http.get('/task-runs', { params: { taskId, page, size } })),

  getRun: async (runId: string): Promise<TaskRunDetail> =>
    unwrap<TaskRunDetail>(await http.get(`/task-runs/${encodeURIComponent(runId)}`)),

  cancelRun: async (runId: string): Promise<TaskRunDetail> =>
    unwrap<TaskRunDetail>(await http.post(`/task-runs/${encodeURIComponent(runId)}/cancel`)),

  listRunLogs: async (runId: string, afterSeq = 0, limit = 100): Promise<TaskLog[]> =>
    unwrap<TaskLog[]>(
      await http.get(`/task-runs/${encodeURIComponent(runId)}/logs`, {
        params: { afterSeq, limit },
      }),
    ),
}
