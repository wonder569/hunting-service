import type { AxiosResponse } from 'axios'
import request from '@/utils/request'
import { toPageParams, type PageQuery, type PageResult } from '@/services/crud'

export const groovyScriptGroups = ['智联', '前程无忧', 'BOSS直聘', '系统工具', '其他'] as const
export type GroovyScriptGroup = (typeof groovyScriptGroups)[number]

export interface GroovyScriptListItem {
  group: GroovyScriptGroup
  id: number
  title: string
  description?: string | null
  md5?: string | null
  version?: string | null
  activated?: string | null
}

export interface GroovyScriptForm {
  title: string
  group: GroovyScriptGroup
  description?: string
  version?: string
  activated?: string
  scriptContent?: string
}

export interface GroovyScriptDetail extends GroovyScriptForm {
  id: number
  md5?: string | null
  scriptContent: string
}

export function queryGroovyScriptPage(
  params: PageQuery = {},
): Promise<AxiosResponse<PageResult<GroovyScriptListItem>>> {
  return request.get('/groovy-scripts', { params: toPageParams(params) })
}

export function getGroovyScript(id: number): Promise<AxiosResponse<GroovyScriptDetail>> {
  return request.get(`/groovy-scripts/${id}`)
}

export function createGroovyScript(
  data: GroovyScriptForm,
): Promise<AxiosResponse<GroovyScriptDetail>> {
  return request.post('/groovy-scripts', data)
}

export function updateGroovyScript(
  id: number,
  data: GroovyScriptForm,
): Promise<AxiosResponse<GroovyScriptDetail>> {
  return request.put(`/groovy-scripts/${id}`, data)
}

export function toggleGroovyScript(id: number): Promise<AxiosResponse<GroovyScriptDetail>> {
  return request.post(`/groovy-scripts/${id}/toggle`)
}

export function deleteGroovyScript(id: number): Promise<AxiosResponse<{ success: boolean }>> {
  return request.delete(`/groovy-scripts/${id}`)
}
