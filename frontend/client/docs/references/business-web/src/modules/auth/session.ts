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
  demo: z.boolean().optional(),
})

export type EmployeeClaims = z.infer<typeof claimsSchema>
export type LogoutReason = 'logout' | 'expired' | 'unauthorized' | 'invalid-session'
export const isDemoMode = import.meta.env.DEV && import.meta.env.VITE_ENABLE_MOCKS === 'true'
export const sessionStorageKey = `shawarma.session.${isDemoMode ? 'demo' : 'live'}`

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

export const useSessionStore = defineStore('session', () => {
  const token = ref<string | null>(null)
  const employee = ref<EmployeeClaims | null>(null)
  const generation = ref(0)
  const initialized = ref(false)
  const logoutReason = ref<LogoutReason | null>(null)
  const profile = shallowRef<Employee | null>(null)
  const profileError = shallowRef<unknown>(null)
  const profilePending = ref(false)
  const profileCheckedAt = ref(0)
  const accessGeneration = ref(0)
  const managementDenied = ref(false)
  let profileRequest: Promise<Employee> | null = null
  let profileController: AbortController | undefined
  let expiryTimer: ReturnType<typeof setTimeout> | undefined
  onScopeDispose(() => {
    clearTimeout(expiryTimer)
    profileController?.abort()
  })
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

  function removeStoredToken() {
    try {
      sessionStorage.removeItem(sessionStorageKey)
    } catch {
      // In-memory login still works when browser storage is unavailable.
    }
  }

  function logout(reason: LogoutReason = 'logout') {
    clearTimeout(expiryTimer)
    resetProfile()
    token.value = null
    employee.value = null
    logoutReason.value = reason
    removeStoredToken()
    generation.value += 1
  }

  function scheduleExpiry() {
    clearTimeout(expiryTimer)
    if (!employee.value) return
    const remaining = employee.value.exp * 1000 - Date.now()
    if (remaining <= 0) {
      logout('expired')
      return
    }
    expiryTimer = setTimeout(scheduleExpiry, Math.min(remaining, 2_147_483_647))
  }

  function install(accessToken: string) {
    const claims = decodeEmployeeToken(accessToken)
    resetProfile()
    token.value = accessToken
    employee.value = claims
    logoutReason.value = null
    initialized.value = true
    generation.value += 1
    scheduleExpiry()
  }

  function establish(response: TokenResponse) {
    const parsed = tokenResponseSchema.parse(response)
    install(parsed.access_token)
    try {
      sessionStorage.setItem(sessionStorageKey, parsed.access_token)
    } catch {
      // Storage restrictions must not prevent working during the current visit.
    }
  }

  function restore() {
    if (initialized.value) return
    try {
      const saved = sessionStorage.getItem(sessionStorageKey)
      if (saved) install(saved)
    } catch {
      logout('invalid-session')
    } finally {
      initialized.value = true
    }
  }

  function ensureCurrent() {
    if (employee.value && employee.value.exp * 1000 <= Date.now()) logout('expired')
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
          logout('invalid-session')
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

  return {
    token,
    employee,
    generation,
    initialized,
    logoutReason,
    isAuthenticated,
    restore,
    establish,
    logout,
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
