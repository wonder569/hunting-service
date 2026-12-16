import type { AxiosResponse } from 'axios'
import request from '@/utils/request'
import { toPageParams, type PageQuery, type PageResult } from '@/services/crud'

export interface ScheduledTask {
  id?: number
  title: string
  cronExpression: string
  timeZone: string
  enabled: boolean
  scriptContent: string
  paramsJson: string
}

export interface ScheduledTaskForm {
  title: string
  cronExpression: string
  timeZone: string
  enabled: boolean
  scriptContent: string
  paramsJson: string
}

export interface ScheduledTaskLog {
  id: number
  taskId: number
  taskTitle?: string
  triggerType?: string
  status?: string
  startedAt?: string
  finishedAt?: string
  durationMs?: number
  output?: string
  errorMessage?: string
}

export function queryScheduledTaskPage(params: PageQuery = {}): Promise<AxiosResponse<PageResult<ScheduledTask>>> {
  return request.get('/scheduled-tasks', { params: toPageParams(params) })
}

export function getScheduledTask(id: number): Promise<AxiosResponse<ScheduledTask>> {
  return request.get(`/scheduled-tasks/${id}`)
}

export function createScheduledTask(data: ScheduledTaskForm): Promise<AxiosResponse<ScheduledTask>> {
  return request.post('/scheduled-tasks', data)
}

export function updateScheduledTask(id: number, data: ScheduledTaskForm): Promise<AxiosResponse<ScheduledTask>> {
  return request.put(`/scheduled-tasks/${id}`, data)
}

export function deleteScheduledTask(id: number): Promise<AxiosResponse<{ success: boolean }>> {
  return request.delete(`/scheduled-tasks/${id}`)
}

export function toggleScheduledTask(id: number): Promise<AxiosResponse<ScheduledTask>> {
  return request.post(`/scheduled-tasks/${id}/toggle`)
}

export function runScheduledTask(id: number): Promise<AxiosResponse<{ queued: boolean }>> {
  return request.post(`/scheduled-tasks/${id}/run`)
}

export function queryScheduledTaskLogs(id: number, params: PageQuery = {}): Promise<AxiosResponse<PageResult<ScheduledTaskLog>>> {
  return request.get(`/scheduled-tasks/${id}/logs`, { params: toPageParams(params) })
}
