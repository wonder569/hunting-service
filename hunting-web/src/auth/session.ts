import { ref } from 'vue'

const TOKEN_KEY = 'hunting.accessToken'
const USERNAME_KEY = 'hunting.username'

export const currentUsername = ref(localStorage.getItem(USERNAME_KEY) || '')
const accessToken = ref(localStorage.getItem(TOKEN_KEY))
let validatedToken: string | null = null
let sessionVersion = 0

export function getSessionVersion() {
  return sessionVersion
}

export function getAccessToken() {
  return accessToken.value
}

export function setSession(token: string, username: string) {
  sessionVersion += 1
  accessToken.value = token
  currentUsername.value = username
  localStorage.setItem(TOKEN_KEY, token)
  localStorage.setItem(USERNAME_KEY, username)
  validatedToken = token
}

export function clearSession() {
  sessionVersion += 1
  accessToken.value = null
  currentUsername.value = ''
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(USERNAME_KEY)
  validatedToken = null
}

export function hasUsableToken() {
  const token = accessToken.value
  if (!token) {
    return false
  }

  try {
    const payloadPart = token.split('.')[1]
    if (!payloadPart) {
      return false
    }

    const base64 = payloadPart.replace(/-/g, '+').replace(/_/g, '/')
    const decoded = atob(base64.padEnd(Math.ceil(base64.length / 4) * 4, '='))
    const bytes = Uint8Array.from(decoded, (character) => character.charCodeAt(0))
    const payload: unknown = JSON.parse(new TextDecoder().decode(bytes))
    if (
      typeof payload !== 'object'
      || payload === null
      || !('exp' in payload)
      || typeof payload.exp !== 'number'
      || payload.exp <= Date.now() / 1000
    ) {
      return false
    }
    return true
  } catch {
    return false
  }
}

export function isValidatedSession(token: string) {
  return validatedToken === token
}

export function markSessionValidated(token: string, username: string) {
  if (accessToken.value !== token) {
    return
  }
  currentUsername.value = username
  localStorage.setItem(USERNAME_KEY, username)
  validatedToken = token
}
