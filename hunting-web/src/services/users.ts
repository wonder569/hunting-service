import type { AxiosResponse } from 'axios'
import request from '@/utils/request'
import { toPageParams, type PageQuery, type PageResult } from '@/services/crud'

export interface User {
  id?: number
  username: string
  password?: string
  email?: string
  phone?: string
  enabled?: boolean
}

export function queryUserPage(params: PageQuery = {}): Promise<AxiosResponse<PageResult<User>>> {
  return request.get('/users', { params: toPageParams(params) })
}

export function getUser(id: number): Promise<AxiosResponse<User>> {
  return request.get(`/users/${id}`)
}

export function createUser(data: Omit<User, 'id'>): Promise<AxiosResponse<User>> {
  return request.post('/users', data)
}

export function updateUser(id: number, data: User): Promise<AxiosResponse<User>> {
  return request.put(`/users/${id}`, data)
}

export function deleteUser(id: number): Promise<AxiosResponse<{ success: boolean }>> {
  return request.delete(`/users/${id}`)
}
