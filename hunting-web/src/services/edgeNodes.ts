import type { AxiosResponse } from 'axios'
import request from '@/utils/request'
import { toPageParams, type PageQuery, type PageResult } from '@/services/crud'

export interface EdgeNode {
  id?: number
  nodeName: string
  nodeUrl: string
  apiKey?: string
  lastActiveTime?: string
}

export function queryEdgeNodePage(params: PageQuery = {}): Promise<AxiosResponse<PageResult<EdgeNode>>> {
  return request.get('/edge-nodes', { params: toPageParams(params) })
}

export function getEdgeNode(id: number): Promise<AxiosResponse<EdgeNode>> {
  return request.get(`/edge-nodes/${id}`)
}

export function createEdgeNode(data: Omit<EdgeNode, 'id'>): Promise<AxiosResponse<EdgeNode>> {
  return request.post('/edge-nodes', data)
}

export function updateEdgeNode(id: number, data: EdgeNode): Promise<AxiosResponse<EdgeNode>> {
  return request.put(`/edge-nodes/${id}`, data)
}

export function deleteEdgeNode(id: number): Promise<AxiosResponse<{ success: boolean }>> {
  return request.delete(`/edge-nodes/${id}`)
}

export interface NodeToolItem {
  name: string
  title?: string | null
  description?: string | null
  inputSchema?: Record<string, unknown> | null
  system: boolean
}

export interface NodeToolsView {
  nodeId: number
  nodeName: string
  nodeUrl: string
  tools: NodeToolItem[]
  fetchedAt?: string
}

export interface NodeToolSyncResult {
  nodeId: number
  nodeName: string
  success: boolean
  scriptCount: number
  toolCount?: number | null
  message: string
}

export function queryNodeTools(nodeId: number): Promise<AxiosResponse<NodeToolsView>> {
  return request.get(`/edge-nodes/${nodeId}/tools`, { timeout: 30000 })
}

export interface InspectorExchange {
  request: Record<string, unknown>
  response: { result?: Record<string, unknown>; error?: { code: number; message: string }; [key: string]: unknown }
  status: number
  durationMs: number
}

export function inspectNode(nodeId: number, method: string, params: Record<string, unknown>,
  capabilities: Record<string, unknown>, signal?: AbortSignal): Promise<AxiosResponse<InspectorExchange>> {
  return request.post(`/edge-nodes/${nodeId}/inspector/request`, { method, params, capabilities },
    { timeout: 125000, signal })
}

export function syncNodeTools(nodeId: number): Promise<AxiosResponse<NodeToolSyncResult>> {
  return request.post(`/edge-nodes/${nodeId}/tools/sync`, undefined, { timeout: 60000 })
}
