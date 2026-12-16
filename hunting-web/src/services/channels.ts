import type { AxiosResponse } from 'axios'
import request from '@/utils/request'
import { toPageParams, type PageQuery, type PageResult } from '@/services/crud'

export interface Channel {
  id?: number
  channelName: string
  channelUrl?: string
  loginType?: string
  weight: number
  channelDesc?: string
}

export function queryChannelPage(params: PageQuery = {}): Promise<AxiosResponse<PageResult<Channel>>> {
  return request.get('/channels', { params: toPageParams(params) })
}

export function getChannel(id: number): Promise<AxiosResponse<Channel>> {
  return request.get(`/channels/${id}`)
}

export function createChannel(data: Omit<Channel, 'id'>): Promise<AxiosResponse<Channel>> {
  return request.post('/channels', data)
}

export function updateChannel(id: number, data: Channel): Promise<AxiosResponse<Channel>> {
  return request.put(`/channels/${id}`, data)
}

export function deleteChannel(id: number): Promise<AxiosResponse<{ success: boolean }>> {
  return request.delete(`/channels/${id}`)
}
