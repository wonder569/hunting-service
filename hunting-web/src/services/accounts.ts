import type { AxiosResponse } from 'axios'
import request from '@/utils/request'
import { toPageParams, type PageQuery, type PageResult } from '@/services/crud'

export interface Account {
  id?: number
  accountNumber: string
  accountPassword?: string
  accountUsername?: string
  accountDesc?: string
  chatProps?: number
  relateChannel?: number
  relateEdgeNode?: number
}

export function queryAccountPage(params: PageQuery = {}): Promise<AxiosResponse<PageResult<Account>>> {
  return request.get('/accounts', { params: toPageParams(params) })
}

export function getAccount(id: number): Promise<AxiosResponse<Account>> {
  return request.get(`/accounts/${id}`)
}

export function createAccount(data: Omit<Account, 'id'>): Promise<AxiosResponse<Account>> {
  return request.post('/accounts', data)
}

export function updateAccount(id: number, data: Account): Promise<AxiosResponse<Account>> {
  return request.put(`/accounts/${id}`, data)
}

export function deleteAccount(id: number): Promise<AxiosResponse<{ success: boolean }>> {
  return request.delete(`/accounts/${id}`)
}
