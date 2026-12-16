import type { AxiosResponse } from 'axios'
import request from '@/utils/request'
import { toPageParams, type PageQuery, type PageResult } from '@/services/crud'

export interface Task {
  id?: number
  traceId?: string
  taskId: string
  idempotencyKey?: string
  paramsPayload?: string
  resultPayload?: string
  mqRequestKey?: string
  jdId?: string
  ownerId?: string
  source?: string
  eventId?: string
  taskType?: string
  taskStatus?: string
  targetCount?: number
  foundCount?: number
  uploadedCount?: number
}

export function queryTaskPage(params: PageQuery = {}): Promise<AxiosResponse<PageResult<Task>>> {
  return request.get('/tasks', { params: toPageParams(params) })
}

export function getTask(id: number): Promise<AxiosResponse<Task>> {
  return request.get(`/tasks/${id}`)
}

export function createTask(data: Omit<Task, 'id'>): Promise<AxiosResponse<Task>> {
  return request.post('/tasks', data)
}

export function updateTask(id: number, data: Task): Promise<AxiosResponse<Task>> {
  return request.put(`/tasks/${id}`, data)
}

export function deleteTask(id: number): Promise<AxiosResponse<{ success: boolean }>> {
  return request.delete(`/tasks/${id}`)
}
