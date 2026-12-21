import { computed, onScopeDispose, ref } from 'vue'
import { defineStore } from 'pinia'
import type { TokenResponse } from '../../shared/api/schemas'
import { ApiError } from '../../shared/api/errors'
import { queryClient } from '../../shared/api/cache'
import { environment, readStorage, writeStorage } from '../../shared/lib/storage'
import { provider } from '../miniapp/launch'

type Customer = { user_id: number; name: string }
export type SessionContext = { userId: number; generation: number }
export type LogoutReason = 'logout' | 'expired' | 'unauthorized'

type AuthBroadcast =
  | { type: 'token'; response: TokenResponse }
  | { type: 'logout'; reason: LogoutReason }

const sessionKey = `shawarma-client:${environment}:session`
const authChannelName = `shawarma-client:${environment}:auth`
const refreshLockName = `shawarma-client:${environment}:refresh`
const MAX_TIMEOUT_MS = 2_147_483_647
const REFRESH_LEAD_MS = 60_000
const PROACTIVE_RETRY_MS = 15_000

export function decodeCustomerToken(token: string, now = Date.now()): { user: Customer; issuedAt: number; expiresAt: number } {
  const parts = token.split('.')
  if (parts.length !== 3 || !parts[0] || !parts[1] || !parts[2]) throw new Error('Некорректный токен')
  const encoded = parts[1].replace(/-/g, '+').replace(/_/g, '/')
  const binary = atob(encoded.padEnd(Math.ceil(encoded.length / 4) * 4, '='))
  const claims = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(Uint8Array.from(binary, (letter) => letter.charCodeAt(0)))) as Record<string, unknown>
  if (
    claims.role !== 'ROLE_CUSTOMER' ||
    typeof claims.name !== 'string' ||
    !claims.name.trim() ||
    typeof claims.user_id !== 'number' ||
    !Number.isSafeInteger(claims.user_id) ||
    claims.user_id <= 0 ||
    typeof claims.exp !== 'number' ||
    !Number.isFinite(claims.exp) ||
    claims.exp * 1000 <= now
  ) throw new Error('Сессия недействительна')
  if (claims.iat !== undefined) {
    if (typeof claims.iat !== 'number' || !Number.isFinite(claims.iat) || claims.iat < 0 || claims.exp <= claims.iat) {
      throw new Error('Сессия недействительна')
    }
  }
  if (claims.jti !== undefined && (typeof claims.jti !== 'string' || !claims.jti.length)) {
    throw new Error('Сессия недействительна')
  }
  const issuedAt = typeof claims.iat === 'number' ? claims.iat * 1000 : now
  return { user: { user_id: claims.user_id, name: claims.name }, issuedAt, expiresAt: claims.exp * 1000 }
}

function leadTimeMs(issuedAt: number, expiresAt: number): number {
  const lifetimeMs = Math.max(1_000, expiresAt - issuedAt)
  return Math.min(REFRESH_LEAD_MS, Math.floor(lifetimeMs * 0.2))
}

export const useSessionStore = defineStore('customer-session', () => {
  const token = ref<string | null>(null)
  const user = ref<Customer | null>(null)
  const generation = ref(0)
  const issuedAt = ref(0)
  const expiresAt = ref(0)
  const initialized = ref(false)
  const logoutReason = ref<LogoutReason | null>(null)
  const restoreError = ref<unknown>(null)
  const isAuthenticated = computed(() => token.value !== null && user.value !== null)

  let expiryTimer: ReturnType<typeof setTimeout> | undefined
  let refreshTimer: ReturnType<typeof setTimeout> | undefined
  let refreshPromise: Promise<boolean> | null = null
  let restorePromise: Promise<boolean> | null = null
  let pendingLogout: Promise<void> | null = null

  const channel = !provider && typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel(authChannelName) : null

  function postBroadcast(message: AuthBroadcast) {
    try { channel?.postMessage(message) } catch { /* Multi-tab sync is best-effort. */ }
  }

  function clearTimers() {
    clearTimeout(expiryTimer)
    clearTimeout(refreshTimer)
    expiryTimer = undefined
    refreshTimer = undefined
  }

  function clearPrivate() {
    void queryClient.cancelQueries({ queryKey: ['private'] })
    queryClient.removeQueries({ queryKey: ['private'] })
    if (typeof window !== 'undefined') window.dispatchEvent(new Event('customer-session-change'))
  }

  function scheduleTimers() {
    clearTimers()
    if (!user.value) return
    const now = Date.now()
    const remaining = expiresAt.value - now
    if (remaining <= 0) {
      clearLocalSession('expired', false)
      return
    }
    expiryTimer = setTimeout(() => {
      if (user.value && expiresAt.value <= Date.now()) clearLocalSession('expired', false)
      else scheduleTimers()
    }, Math.min(remaining, MAX_TIMEOUT_MS))

    const leadMs = leadTimeMs(issuedAt.value, expiresAt.value)
    const refreshIn = Math.max(0, remaining - leadMs)
    refreshTimer = setTimeout(() => {
      void runProactiveRefresh(leadMs)
    }, Math.min(refreshIn, MAX_TIMEOUT_MS))
  }

  async function runProactiveRefresh(leadMs: number) {
    if (!user.value) return
    try {
      await refresh({ minValidityMs: leadMs })
    } catch (error) {
      if (error instanceof ApiError && (error.status === 401 || error.status === 403 || error.kind === 'session-changed')) {
        if (error.kind !== 'session-changed') clearLocalSession('expired', true)
        return
      }
      if (user.value) {
        const remaining = expiresAt.value - Date.now()
        if (remaining > 0) {
          clearTimeout(refreshTimer)
          refreshTimer = setTimeout(() => { void runProactiveRefresh(leadMs) }, Math.min(PROACTIVE_RETRY_MS, Math.max(500, remaining - 500)))
        }
      }
    }
  }

  function clearLocalSession(reason: LogoutReason = 'logout', broadcast = false) {
    clearTimers()
    token.value = null
    user.value = null
    issuedAt.value = 0
    expiresAt.value = 0
    logoutReason.value = reason
    restoreError.value = null
    generation.value += 1
    writeStorage('session', sessionKey, null)
    clearPrivate()
    if (broadcast) postBroadcast({ type: 'logout', reason })
  }

  function logout(reason: LogoutReason = 'logout') {
    clearLocalSession(reason, true)
  }

  function startServerLogout(): Promise<void> {
    const task: Promise<void> = import('../../shared/api/client')
      .then(({ api }) => api.logoutSession())
      .then(() => undefined)
      .catch(() => undefined)
      .finally(() => { if (pendingLogout === task) pendingLogout = null })
    pendingLogout = task
    return task
  }

  async function waitForPendingLogout(): Promise<void> {
    if (pendingLogout) await pendingLogout
  }

  async function signOut(reason: LogoutReason = 'logout'): Promise<void> {
    clearLocalSession(reason, true)
    await startServerLogout()
  }

  function installSession(response: TokenResponse, incrementGeneration: boolean, broadcast: boolean) {
    const decoded = decodeCustomerToken(response.access_token)
    clearTimers()
    if (incrementGeneration) generation.value += 1
    token.value = response.access_token
    user.value = decoded.user
    issuedAt.value = decoded.issuedAt
    expiresAt.value = decoded.expiresAt
    logoutReason.value = null
    restoreError.value = null
    initialized.value = true
    if (!provider) writeStorage('session', sessionKey, response.access_token)
    if (incrementGeneration) clearPrivate()
    scheduleTimers()
    if (broadcast) postBroadcast({ type: 'token', response })
  }

  function login(response: TokenResponse, broadcast = true) {
    installSession(response, true, broadcast)
  }

  function applyRefreshedToken(response: TokenResponse, broadcast = true) {
    const decoded = decodeCustomerToken(response.access_token)
    if (!isAuthenticated.value || !user.value || decoded.user.user_id !== user.value.user_id) {
      installSession(response, true, broadcast)
      return
    }
    installSession(response, false, broadcast)
  }

  function hasRemainingValidity(minValidityMs = 0): boolean {
    if (!token.value || !user.value) return false
    return expiresAt.value - Date.now() > minValidityMs
  }

  async function withCrossTabLock<T>(work: () => Promise<T>): Promise<T> {
    if (typeof navigator !== 'undefined' && navigator.locks?.request) {
      return navigator.locks.request(refreshLockName, {}, () => work())
    }
    return work()
  }

  async function refresh(options: { failedToken?: string | null; minValidityMs?: number } = {}): Promise<boolean> {
    if (refreshPromise) return refreshPromise
    const startingGeneration = generation.value
    const minValidityMs = options.minValidityMs ?? 5_000
    const failedToken = options.failedToken

    const task = withCrossTabLock(async () => {
      if (generation.value !== startingGeneration) {
        throw new ApiError('Сессия изменилась', { kind: 'session-changed' })
      }
      if (failedToken !== undefined && failedToken !== null) {
        if (token.value !== null && token.value !== failedToken && hasRemainingValidity(5_000)) {
          return true
        }
      } else if (hasRemainingValidity(minValidityMs)) {
        return true
      }

      const { api } = await import('../../shared/api/client')
      const response = await api.refreshSession()
      if (generation.value !== startingGeneration) {
        throw new ApiError('Сессия изменилась', { kind: 'session-changed' })
      }
      const next = decodeCustomerToken(response.access_token)
      if (user.value && next.user.user_id !== user.value.user_id) {
        if (provider) clearLocalSession('unauthorized', false)
        else login(response, true)
        throw new ApiError('Сессия изменилась', { kind: 'session-changed' })
      }
      applyRefreshedToken(response, true)
      return true
    }).finally(() => {
      if (refreshPromise === task) refreshPromise = null
    })

    refreshPromise = task
    return task
  }

  async function ensureFreshToken(minValidityMs = 5_000): Promise<void> {
    if (!initialized.value) await restore()
    const effectiveValidity = user.value
      ? Math.max(500, Math.min(minValidityMs, Math.floor(Math.max(1_000, expiresAt.value - issuedAt.value) * 0.25)))
      : minValidityMs
    if (hasRemainingValidity(effectiveValidity)) return
    if (!token.value && !user.value) return
    try {
      await refresh({ minValidityMs: effectiveValidity })
    } catch (error) {
      if (error instanceof ApiError && (error.status === 401 || error.status === 403 || error.kind === 'session-changed')) {
        if (error.kind !== 'session-changed') clearLocalSession('expired', true)
        throw error
      }
      if (!ensureCurrent()) throw error
    }
  }

  async function restore(): Promise<boolean> {
    if (provider) {
      initialized.value = true
      return isAuthenticated.value
    }
    if (initialized.value) return isAuthenticated.value
    if (restorePromise) return restorePromise
    const task = (async () => {
      restoreError.value = null
      let hadStoredToken = false
      const saved = readStorage('session', sessionKey)
      if (saved) {
        hadStoredToken = true
        try {
          login({ access_token: saved, token_type: 'Bearer', expires_in: 1 }, false)
          return true
        } catch {
          writeStorage('session', sessionKey, null)
        }
      }

      try {
        await refresh({ minValidityMs: 5_000 })
        return isAuthenticated.value
      } catch (error) {
        if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
          restoreError.value = null
          if (hadStoredToken) logoutReason.value = 'expired'
          return false
        }
        restoreError.value = error
        return false
      } finally {
        initialized.value = true
      }
    })().finally(() => {
      if (restorePromise === task) restorePromise = null
    })
    restorePromise = task
    return task
  }

  async function retryRestore(): Promise<boolean> {
    initialized.value = false
    restoreError.value = null
    return restore()
  }

  function ensureCurrent() {
    if (token.value && expiresAt.value <= Date.now()) clearLocalSession('expired', false)
    return isAuthenticated.value
  }

  function capture(): SessionContext | null {
    if (!ensureCurrent() || !user.value || !token.value) return null
    return { userId: user.value.user_id, generation: generation.value }
  }

  function matches(context: SessionContext) {
    return generation.value === context.generation && user.value?.user_id === context.userId
  }

  if (channel) {
    channel.addEventListener('message', (event: MessageEvent<AuthBroadcast>) => {
      const payload = event.data
      if (!payload || typeof payload !== 'object') return
      if (payload.type === 'logout') {
        if (token.value !== null || user.value !== null) clearLocalSession(payload.reason, false)
        return
      }
      if (payload.type === 'token') {
        const previousUserId = user.value?.user_id
        try {
          applyRefreshedToken(payload.response, false)
          if (previousUserId !== undefined && user.value?.user_id !== previousUserId && typeof window !== 'undefined') {
            window.dispatchEvent(new Event('customer-account-switched'))
          }
        } catch { /* Ignore invalid broadcast. */ }
      }
    })
  }

  const checkVisibilityRefresh = () => {
    if (!user.value) return
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return
    const leadMs = leadTimeMs(issuedAt.value, expiresAt.value)
    if (!hasRemainingValidity(leadMs)) void runProactiveRefresh(leadMs)
  }

  if (typeof window !== 'undefined') {
    window.addEventListener('focus', checkVisibilityRefresh)
    window.addEventListener('online', checkVisibilityRefresh)
  }
  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', checkVisibilityRefresh)
  }

  onScopeDispose(() => {
    clearTimers()
    channel?.close()
    if (typeof window !== 'undefined') {
      window.removeEventListener('focus', checkVisibilityRefresh)
      window.removeEventListener('online', checkVisibilityRefresh)
    }
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', checkVisibilityRefresh)
    }
  })

  return {
    token,
    user,
    generation,
    issuedAt,
    expiresAt,
    initialized,
    logoutReason,
    restoreError,
    isAuthenticated,
    login,
    logout,
    signOut,
    waitForPendingLogout,
    restore,
    retryRestore,
    refresh,
    hasRemainingValidity,
    ensureFreshToken,
    ensureCurrent,
    capture,
    matches,
  }
})
