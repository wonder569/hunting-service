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
  callbackStatus?: string | null
  callbackBlockedStatus?: string | null
  callbackError?: string | null
}

export interface HuntingUpload {
  id: number
  taskId: string
  candidateId: number
  status: string
  attempts: number
  externalId: string | null
  fileName: string | null
  lastError: string | null
}

export type HuntingUploadReconciliation =
  | { action: 'CONFIRM_SENT'; expectedAttempts: number; assetId: string }
  | { action: 'CONFIRM_NOT_SENT_RELEASE' | 'CONFIRM_NOT_SENT_RETRY'; expectedAttempts: number; assetId?: never }

export function retryHuntingCallback(id: number): Promise<AxiosResponse<Task>> {
  return request.post(`/tasks/${id}/hunting-callback/retry`)
}

export function queryUnknownHuntingUploads(id: number, page: number): Promise<AxiosResponse<HuntingUpload[]>> {
  return request.get(`/tasks/${id}/hunting-uploads/unknown`, { params: { page } })
}

export function reconcileHuntingUpload(id: number, uploadId: number, data: HuntingUploadReconciliation): Promise<AxiosResponse<HuntingUpload>> {
  return request.post(`/tasks/${id}/hunting-uploads/${uploadId}/reconcile`, data)
}

export interface TaskAttemptRequest {
  taskId: string
  channelId: number
  toolName: string
  arguments?: Record<string, unknown>
  jobKey?: string
  priority?: number
}

export interface TaskAttempt {
  id: number
  taskId: string
  channelId: number | null
  nodeId: number | null
  status: string
  toolName: string
  jobId: string | null
  errorCode: string | null
  reason: string | null
}

export function enqueueTaskAttempt(data: TaskAttemptRequest): Promise<AxiosResponse<TaskAttempt>> {
  return request.post('/task-attempts', data)
}

export function queryTaskAttempts(taskId: string): Promise<AxiosResponse<TaskAttempt[]>> {
  return request.get(`/task-attempts/by-task/${encodeURIComponent(taskId)}`)
}

export interface TaskAttemptReviewResolution {
  status: 'FAILED' | 'CANCELLED'
  reason: string
}

export function resolveTaskAttemptReview(id: number, data: TaskAttemptReviewResolution): Promise<AxiosResponse<{ success: boolean }>> {
  return request.post(`/task-attempts/${id}/review-resolution`, data)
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
