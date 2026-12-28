import type { AxiosResponse } from 'axios'
import request from '@/utils/request'

/** AI 生成脚本请求体（对齐后端 AiGenerateScriptForm）。 */
export interface AiGenerateScriptForm {
  title?: string
  description?: string
  requirement: string
  domSnapshot?: string
  referenceScript?: string
  /** 非空 = 基于现有脚本修改；空 = 从零生成。 */
  scriptContent?: string
}

/** AI 生成脚本结果（对齐后端 AiGenerateScriptResult）。 */
export interface AiGenerateScriptResult {
  id: number
  title: string
  description: string | null
  version: string | null
  activated: string | null
  scriptContent: string
}

/** 探活请求体。 */
export interface AiProbeForm {
  nodeId?: number
  accountId?: number
  accountNumber?: string
  action?: 'snapshot' | 'query' | 'inspect'
  selector?: string
  x?: number
  y?: number
}

/** 探活结果：snapshot 为解析后的 DOM 快照（对象/文本），raw 为原始响应。 */
export interface AiProbeResult {
  action: string
  snapshot: unknown
  raw: unknown
}

/** 探活 + 生成合并请求体。 */
export interface AiProbeAndGenerateForm extends AiProbeForm {
  title?: string
  description?: string
  requirement: string
  referenceScript?: string
  scriptContent?: string
}

/** 仅生成（不探活）。 */
export function generateScript(
  data: AiGenerateScriptForm,
): Promise<AxiosResponse<AiGenerateScriptResult>> {
  return request.post('/ai/generate-script', data, { timeout: 180000 })
}

export interface AiRepairScriptForm {
  goal: string
  scriptContent: string
  originalInput?: string
  originalOutput?: string
}

export function repairScript(data: AiRepairScriptForm) {
  return request.post<{ scriptContent: string }>('/ai/repair-script', data, { timeout: 180000 })
}

/** 仅探活：驱动节点执行 dom-probe 返回 DOM 快照。 */
export function probeDom(data: AiProbeForm): Promise<AxiosResponse<AiProbeResult>> {
  return request.post('/ai/probe', data, { timeout: 130000 })
}

/** 自动探活 + 生成：探活结果自动喂给 AI。 */
export function probeAndGenerate(
  data: AiProbeAndGenerateForm,
): Promise<AxiosResponse<AiGenerateScriptResult>> {
  return request.post('/ai/probe-and-generate', data, { timeout: 180000 })
}
