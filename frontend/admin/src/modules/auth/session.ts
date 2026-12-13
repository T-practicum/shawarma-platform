import { defineStore } from 'pinia'
import { computed, onScopeDispose, ref, shallowRef } from 'vue'
import { z } from 'zod'
import {
  safeIdSchema,
  tokenResponseSchema,
  type Employee,
  type TokenResponse,
} from '../../shared/api/models'
import { ApiError } from '../../shared/api/errors'

const claimsSchema = z.object({
  employee_id: safeIdSchema,
  place_id: safeIdSchema,
  role: z.enum(['COOK', 'MANAGER']),
  full_name: z.string().min(1),
  sub: z.string().min(1),
  iat: z.number().int().nonnegative().max(Number.MAX_SAFE_INTEGER),
  exp: z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
  jti: z.string().min(1).optional(),
  demo: z.boolean().optional(),
})

export type EmployeeClaims = z.infer<typeof claimsSchema>
export type LogoutReason = 'logout' | 'expired' | 'unauthorized' | 'invalid-session'
export const sessionIdentitySchema = z.object({
  employeeId: safeIdSchema,
  placeId: safeIdSchema,
  username: z.string().min(1),
})
export type SessionIdentity = z.infer<typeof sessionIdentitySchema>

export function getSessionIdentity(claims: EmployeeClaims | null): SessionIdentity | null {
  return claims
    ? { employeeId: claims.employee_id, placeId: claims.place_id, username: claims.sub }
    : null
}

export function matchesSessionIdentity(
  marker: SessionIdentity,
  claims: EmployeeClaims | null,
): boolean {
  return (
    claims !== null &&
    marker.employeeId === claims.employee_id &&
    marker.placeId === claims.place_id &&
    marker.username === claims.sub
  )
}
export const isDemoMode = import.meta.env.DEV && import.meta.env.VITE_ENABLE_MOCKS === 'true'
export const sessionStorageKey = `shawarma.session.${isDemoMode ? 'demo' : 'live'}`
const authChannelName = `shawarma.business.auth.${isDemoMode ? 'demo' : 'live'}`
const refreshLockName = `shawarma.business.refresh.${isDemoMode ? 'demo' : 'live'}`
const MAX_TIMEOUT_MS = 2_147_483_647
const REFRESH_LEAD_MS = 60_000
const PROACTIVE_RETRY_MS = 15_000

type AuthBroadcast =
  | { type: 'token'; response: TokenResponse }
  | { type: 'logout'; reason: LogoutReason }

/** Reads display claims only. The API remains responsible for JWT signature verification. */
export function decodeEmployeeToken(token: string, now = Date.now()): EmployeeClaims {
  const parts = token.split('.')
  if (parts.length !== 3 || !parts[0] || !parts[1] || !parts[2]) throw new Error('Invalid token')
  const payload = parts[1].replace(/-/g, '+').replace(/_/g, '/')
  const padded = payload.padEnd(Math.ceil(payload.length / 4) * 4, '=')
  const bytes = Uint8Array.from(atob(padded), (character) => character.charCodeAt(0))
  const claims = claimsSchema.parse(
    JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes)),
  )
  if (claims.exp * 1000 <= now || claims.exp <= claims.iat) throw new Error('Expired token')
  if ((claims.demo === true) !== isDemoMode) throw new Error('Token belongs to another environment')
  return claims
}

function leadTimeMs(claims: EmployeeClaims): number {
  const lifetimeMs = Math.max(1_000, (claims.exp - claims.iat) * 1_000)
  return Math.min(REFRESH_LEAD_MS, Math.floor(lifetimeMs * 0.2))
}

export const useSessionStore = defineStore('session', () => {
  const token = ref<string | null>(null)
  const employee = ref<EmployeeClaims | null>(null)
  const generation = ref(0)
  const initialized = ref(false)
  const logoutReason = ref<LogoutReason | null>(null)
  const restoreError = shallowRef<unknown>(null)
  const profile = shallowRef<Employee | null>(null)
  const profileError = shallowRef<unknown>(null)
  const profilePending = ref(false)
  const profileCheckedAt = ref(0)
  const accessGeneration = ref(0)
  const managementDenied = ref(false)
  let profileRequest: Promise<Employee> | null = null
  let profileController: AbortController | undefined
  let refreshPromise: Promise<boolean> | null = null
  let restorePromise: Promise<boolean> | null = null
  let pendingLogout: Promise<void> | null = null
  let lostStoredToken = false
  let refreshTimer: ReturnType<typeof setTimeout> | undefined
  let expiryTimer: ReturnType<typeof setTimeout> | undefined

  const channel =
    typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel(authChannelName) : null

  function postBroadcast(message: AuthBroadcast) {
    try {
      channel?.postMessage(message)
    } catch {
      // BroadcastChannel is an optimization for multi-tab sync.
    }
  }

  const isAuthenticated = computed(() => token.value !== null && employee.value !== null)
  const canManage = computed(
    () =>
      isAuthenticated.value &&
      !managementDenied.value &&
      employee.value?.role === 'MANAGER' &&
      profile.value?.role === 'MANAGER' &&
      profile.value.is_active,
  )
  const roleChanged = computed(
    () => profile.value !== null && profile.value.role !== employee.value?.role,
  )

  function clearTimers() {
    clearTimeout(refreshTimer)
    clearTimeout(expiryTimer)
    refreshTimer = undefined
    expiryTimer = undefined
  }

  function resetProfile() {
    profileController?.abort()
    profileController = undefined
    profileRequest = null
    profile.value = null
    profileError.value = null
    profilePending.value = false
    profileCheckedAt.value = 0
    managementDenied.value = false
    accessGeneration.value += 1
  }

  function persistToken(accessToken: string) {
    try {
      sessionStorage.setItem(sessionStorageKey, accessToken)
    } catch {
      // Storage restrictions must not prevent working during the current visit.
    }
  }

  function removeStoredToken() {
    try {
      sessionStorage.removeItem(sessionStorageKey)
    } catch {
      // In-memory login still works when browser storage is unavailable.
    }
  }

  function clearLocalSession(reason: LogoutReason = 'logout', broadcast = false) {
    clearTimers()
    resetProfile()
    token.value = null
    employee.value = null
    logoutReason.value = reason
    restoreError.value = null
    lostStoredToken = false
    removeStoredToken()
    generation.value += 1
    if (broadcast) postBroadcast({ type: 'logout', reason })
  }

  function startServerLogout(): Promise<void> {
    const task = import('../../shared/api/operations')
      .then(({ logoutSession }) => logoutSession())
      .catch(() => undefined)
      .finally(() => {
        if (pendingLogout === task) pendingLogout = null
      })
    pendingLogout = task
    return task
  }

  async function waitForPendingLogout(): Promise<void> {
    if (pendingLogout) await pendingLogout
  }

  function logout(reason: LogoutReason = 'logout') {
    const hadToken = token.value !== null
    clearLocalSession(reason, true)
    if (reason === 'logout' && hadToken) {
      void startServerLogout()
    }
  }

  async function signOut(reason: LogoutReason = 'logout'): Promise<void> {
    clearLocalSession(reason, true)
    await startServerLogout()
  }

  function scheduleExpiry() {
    clearTimers()
    if (!employee.value) return
    const claims = employee.value
    const now = Date.now()
    const remaining = claims.exp * 1000 - now
    if (remaining <= 0) {
      clearLocalSession('expired')
      return
    }
    expiryTimer = setTimeout(() => {
      if (employee.value && employee.value.exp * 1000 <= Date.now()) {
        clearLocalSession('expired')
      } else {
        scheduleExpiry()
      }
    }, Math.min(remaining, MAX_TIMEOUT_MS))

    const leadMs = leadTimeMs(claims)
    const refreshIn = Math.max(0, remaining - leadMs)
    refreshTimer = setTimeout(() => {
      void runProactiveRefresh(leadMs)
    }, Math.min(refreshIn, MAX_TIMEOUT_MS))
  }

  async function runProactiveRefresh(leadMs: number) {
    if (!employee.value) return
    try {
      await refresh({ minValidityMs: leadMs })
    } catch (error) {
      if (
        error instanceof ApiError &&
        (error.status === 401 || error.status === 403 || error.kind === 'session-changed')
      ) {
        if (error.kind !== 'session-changed') clearLocalSession('expired', true)
        return
      }
      // Transient failure while current access token is still valid: retry before expiry.
      if (employee.value) {
        const remaining = employee.value.exp * 1000 - Date.now()
        if (remaining > 0) {
          clearTimeout(refreshTimer)
          refreshTimer = setTimeout(
            () => {
              void runProactiveRefresh(leadMs)
            },
            Math.min(PROACTIVE_RETRY_MS, Math.max(500, remaining - 500)),
          )
        }
      }
    }
  }

  function install(accessToken: string) {
    const claims = decodeEmployeeToken(accessToken)
    resetProfile()
    token.value = accessToken
    employee.value = claims
    logoutReason.value = null
    restoreError.value = null
    lostStoredToken = false
    initialized.value = true
    generation.value += 1
    scheduleExpiry()
  }

  function establish(response: TokenResponse, broadcast = true) {
    const parsed = tokenResponseSchema.parse(response)
    install(parsed.access_token)
    persistToken(parsed.access_token)
    if (broadcast) postBroadcast({ type: 'token', response: parsed })
  }

  function applyRefreshedToken(response: TokenResponse, broadcast = true) {
    const parsed = tokenResponseSchema.parse(response)
    const claims = decodeEmployeeToken(parsed.access_token)
    const current = employee.value
    if (
      !isAuthenticated.value ||
      !current ||
      claims.employee_id !== current.employee_id ||
      claims.place_id !== current.place_id ||
      claims.sub !== current.sub
    ) {
      establish(parsed, broadcast)
      return
    }
    const roleDiffers = claims.role !== current.role
    token.value = parsed.access_token
    employee.value = claims
    logoutReason.value = null
    restoreError.value = null
    initialized.value = true
    if (roleDiffers) accessGeneration.value += 1
    persistToken(parsed.access_token)
    scheduleExpiry()
    if (broadcast) postBroadcast({ type: 'token', response: parsed })
  }

  function hasRemainingValidity(minValidityMs = 0): boolean {
    if (!token.value || !employee.value) return false
    return employee.value.exp * 1000 - Date.now() > minValidityMs
  }

  async function withCrossTabLock<T>(work: () => Promise<T>): Promise<T> {
    if (typeof navigator !== 'undefined' && navigator.locks?.request) {
      return navigator.locks.request(refreshLockName, work)
    }
    return work()
  }

  async function refresh(
    options: { failedToken?: string | null; minValidityMs?: number } = {},
  ): Promise<boolean> {
    if (refreshPromise) return refreshPromise
    const startingGeneration = generation.value
    const minValidityMs = options.minValidityMs ?? 5_000
    const failedToken = options.failedToken

    const request = withCrossTabLock(async () => {
      if (generation.value !== startingGeneration) {
        throw new ApiError('Session changed', { kind: 'session-changed' })
      }
      if (failedToken !== undefined && failedToken !== null) {
        if (token.value !== null && token.value !== failedToken && hasRemainingValidity(5_000)) {
          return true
        }
      } else if (hasRemainingValidity(minValidityMs)) {
        return true
      }

      const { refreshSession } = await import('../../shared/api/operations')
      const response = await refreshSession()
      if (generation.value !== startingGeneration) {
        throw new ApiError('Session changed', { kind: 'session-changed' })
      }
      const nextClaims = decodeEmployeeToken(response.access_token)
      const currentClaims = employee.value
      if (
        currentClaims &&
        (nextClaims.employee_id !== currentClaims.employee_id ||
          nextClaims.place_id !== currentClaims.place_id ||
          nextClaims.sub !== currentClaims.sub)
      ) {
        establish(response)
        throw new ApiError('Сессия изменилась.', { kind: 'session-changed' })
      }
      applyRefreshedToken(response)
      return true
    }).finally(() => {
      if (refreshPromise === request) refreshPromise = null
    })

    refreshPromise = request
    return request
  }

  async function ensureFreshToken(minValidityMs = 5_000): Promise<void> {
    if (!initialized.value) await restore()
    const effectiveValidity = employee.value
      ? Math.max(
          500,
          Math.min(
            minValidityMs,
            Math.floor(Math.max(1_000, (employee.value.exp - employee.value.iat) * 1_000) * 0.25),
          ),
        )
      : minValidityMs
    if (hasRemainingValidity(effectiveValidity)) return
    if (!token.value && !employee.value) return
    try {
      await refresh({ minValidityMs: effectiveValidity })
    } catch (error) {
      if (
        error instanceof ApiError &&
        (error.status === 401 || error.status === 403 || error.kind === 'session-changed')
      ) {
        if (error.kind !== 'session-changed') clearLocalSession('expired', true)
        throw error
      }
      // If current access JWT hasn't expired yet, let caller proceed or decide.
      if (!ensureCurrent()) throw error
    }
  }

  async function restore(): Promise<boolean> {
    if (initialized.value) return isAuthenticated.value
    if (restorePromise) return restorePromise
    const task = (async () => {
      restoreError.value = null
      try {
        const saved = sessionStorage.getItem(sessionStorageKey)
        if (saved) {
          lostStoredToken = true
          install(saved)
          return true
        }
      } catch {
        removeStoredToken()
      }

      try {
        await refresh({ minValidityMs: 5_000 })
        lostStoredToken = false
        return isAuthenticated.value
      } catch (error) {
        if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
          restoreError.value = null
          if (lostStoredToken) logoutReason.value = 'expired'
          lostStoredToken = false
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
    if (employee.value && employee.value.exp * 1000 <= Date.now()) clearLocalSession('expired')
    return isAuthenticated.value
  }

  function denyManagement() {
    if (managementDenied.value) return
    managementDenied.value = true
    accessGeneration.value += 1
  }

  function refreshProfile(signal?: AbortSignal): Promise<Employee> {
    if (!ensureCurrent())
      return Promise.reject(
        new ApiError('Сессия завершилась. Войдите снова.', { kind: 'http', status: 401 }),
      )
    if (profileRequest) return profileRequest
    const currentGeneration = generation.value
    const controller = new AbortController()
    profileController = controller
    const abort = () => controller.abort(signal?.reason)
    if (signal?.aborted) abort()
    else signal?.addEventListener('abort', abort, { once: true })
    profilePending.value = true
    const request = import('../../shared/api/operations')
      .then(({ getCurrentEmployee }) => getCurrentEmployee(controller.signal))
      .then((current) => {
        if (generation.value !== currentGeneration)
          throw new ApiError('Сессия изменилась.', { kind: 'session-changed' })
        const claims = employee.value!
        if (
          current.id !== claims.employee_id ||
          current.place_id !== claims.place_id ||
          current.username !== claims.sub ||
          !current.is_active
        ) {
          clearLocalSession('invalid-session')
          throw new ApiError('Профиль не соответствует сессии. Войдите снова.', {
            kind: 'session-changed',
          })
        }
        const hadManagement = canManage.value
        const previousRole = profile.value?.role
        profile.value = current
        profileCheckedAt.value = Date.now()
        profileError.value = null
        if (
          hadManagement !== canManage.value ||
          (previousRole !== undefined && previousRole !== current.role)
        )
          accessGeneration.value += 1
        return current
      })
      .catch((error: unknown) => {
        if (generation.value === currentGeneration) profileError.value = error
        throw error
      })
      .finally(() => {
        signal?.removeEventListener('abort', abort)
        if (profileRequest === request) {
          profileRequest = null
          profileController = undefined
          profilePending.value = false
        }
      })
    profileRequest = request
    return request
  }

  async function ensureProfile(): Promise<Employee> {
    if (!ensureCurrent())
      throw new ApiError('Сессия завершилась. Войдите снова.', { kind: 'http', status: 401 })
    if (profileRequest) return profileRequest
    if (
      profile.value &&
      profile.value.is_active &&
      !profileError.value &&
      Date.now() >= profileCheckedAt.value &&
      Date.now() - profileCheckedAt.value <= 60_000
    )
      return profile.value
    return refreshProfile()
  }

  if (channel) {
    channel.addEventListener('message', (event: MessageEvent<AuthBroadcast>) => {
      const payload = event.data
      if (!payload || typeof payload !== 'object') return
      if (payload.type === 'logout') {
        if (token.value !== null || employee.value !== null) {
          clearLocalSession(payload.reason, false)
        }
        return
      }
      if (payload.type === 'token') {
        try {
          applyRefreshedToken(payload.response, false)
        } catch {
          // Ignore malformed/expired cross-tab broadcasts.
        }
      }
    })
  }

  const checkVisibilityRefresh = () => {
    if (!employee.value) return
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return
    const leadMs = leadTimeMs(employee.value)
    if (!hasRemainingValidity(leadMs)) {
      void runProactiveRefresh(leadMs)
    }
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
    profileController?.abort()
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
    employee,
    generation,
    initialized,
    logoutReason,
    restoreError,
    isAuthenticated,
    restore,
    retryRestore,
    establish,
    refresh,
    ensureFreshToken,
    logout,
    signOut,
    waitForPendingLogout,
    ensureCurrent,
    profile,
    profileError,
    profilePending,
    profileCheckedAt,
    canManage,
    roleChanged,
    accessGeneration,
    managementDenied,
    refreshProfile,
    ensureProfile,
    denyManagement,
  }
})
