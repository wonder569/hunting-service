import axios, { AxiosError } from 'axios'
import { clearSession, getAccessToken } from '@/auth/session'

export class ApiError extends Error {
  readonly status?: number

  constructor(message: string, status?: number) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

const request = axios.create({
  baseURL: '/api',
  timeout: 10000,
  headers: {
    Accept: 'application/json',
  },
})

request.interceptors.request.use((config) => {
  const token = getAccessToken()
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`)
  }
  return config
})

request.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    if (!axios.isAxiosError(error)) {
      return Promise.reject(error)
    }

    const status = error.response?.status
    const url = error.config?.url?.replace(/\/+$/, '')
    if (status === 401 && url !== '/login') {
      clearSession()
      window.dispatchEvent(new Event('auth:expired'))
    }

    return Promise.reject(toApiError(error))
  },
)

function toApiError(error: AxiosError<unknown>) {
  const status = error.response?.status
  const body: unknown = error.response?.data
  const serverMessage = (
    typeof body === 'object'
    && body !== null
    && 'message' in body
    && typeof body.message === 'string'
  ) ? body.message : undefined

  const message = serverMessage
    || (status ? `请求失败（${status}）` : '无法连接服务器，请检查网络后重试')
  return new ApiError(message, status)
}

export default request
export { request }