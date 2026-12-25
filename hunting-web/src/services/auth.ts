import request, { refreshAccessToken } from '@/utils/request'
import {
  getAccessToken,
  hasUsableToken,
  isValidatedSession,
  markSessionValidated,
  setSession,
} from '@/auth/session'

interface LoginResponse {
  code?: number
  message?: string
  username?: string
  accessToken?: string
}

interface CurrentUserResponse {
  username: string
}

export async function login(username: string, password: string) {
  const response = await request.post<LoginResponse>('/login', { username, password })
  const { accessToken } = response.data
  if (!accessToken) {
    throw new Error('登录响应缺少访问令牌')
  }
  setSession(accessToken, response.data.username || username)
}

export async function validateSession() {
  if (getAccessToken() && !hasUsableToken()) {
    await refreshAccessToken()
  }
  const token = getAccessToken()
  if (!token) {
    throw new Error('未登录')
  }
  if (isValidatedSession(token)) {
    return
  }
  const response = await request.get<CurrentUserResponse>('/auth/me')
  markSessionValidated(token, response.data.username)
}
