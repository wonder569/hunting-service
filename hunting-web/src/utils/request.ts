import axios, { AxiosError } from 'axios'
import { clearSession, getAccessToken, getSessionVersion, hasUsableToken, setSession } from '@/auth/session'

const authRequest = axios.create({
  baseURL: '/api',
  timeout: 10000,
  headers: { Accept: 'application/json', 'X-Requested-With': 'XMLHttpRequest' },
})
let refreshPromise: Promise<void> | null = null
let loggingOut = false

export function refreshAccessToken() {
  if (loggingOut) return Promise.reject(new Error('正在退出登录'))
  if (!refreshPromise) {
    const version = getSessionVersion()
    refreshPromise = authRequest.post<{ accessToken: string; username: string }>('/auth/refresh')
      .then(({ data }) => {
        if (version !== getSessionVersion() || loggingOut) throw new Error('登录状态已变更')
        if (!data.accessToken || !data.username) throw new Error('刷新响应缺少登录信息')
        setSession(data.accessToken, data.username)
      })
      .catch((error: unknown) => {
        if (axios.isAxiosError(error) && error.response?.status === 401 && version === getSessionVersion()) {
          clearSession()
          window.dispatchEvent(new Event('auth:expired'))
        }
        throw error
      })
      .finally(() => { refreshPromise = null })
  }
  return refreshPromise
}

export async function logoutSession() {
  loggingOut = true
  try {
    await refreshPromise?.catch(() => undefined)
    await authRequest.post('/auth/logout')
    clearSession()
  } finally {
    loggingOut = false
  }
}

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

request.interceptors.request.use(async (config) => {
  if (config.url !== '/login' && getAccessToken() && !hasUsableToken()) {
    await refreshAccessToken()
  }
  const token = getAccessToken()
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`)
  }
  return config
})

request.interceptors.response.use(
  (response) => response,
  async (error: unknown) => {
    if (!axios.isAxiosError(error)) {
      return Promise.reject(error)
    }

    const config = error.config as (typeof error.config & { authRetried?: boolean })
    const status = error.response?.status
    const url = config?.url?.replace(/\/+$/, '')
    if (status === 401 && config && url !== '/login' && url !== '/auth/refresh' && url !== '/auth/logout') {
      if (!config.authRetried) {
        config.authRetried = true
        try {
          const sentToken = config.headers.get('Authorization')
          if (!hasUsableToken() || sentToken === `Bearer ${getAccessToken()}`) {
            await refreshAccessToken()
          }
          return request(config)
        } catch (refreshError) {
          return Promise.reject(axios.isAxiosError(refreshError) ? toApiError(refreshError) : refreshError)
        }
      }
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