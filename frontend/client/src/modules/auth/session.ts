import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { TokenResponse } from '../../shared/api/schemas'
import { queryClient } from '../../shared/api/cache'
import { environment, readStorage, writeStorage } from '../../shared/lib/storage'

type Customer = { user_id: number; name: string }
export type SessionContext = { token: string; userId: number; generation: number }
const sessionKey = `shawarma-client:${environment}:session`
export function decodeCustomerToken(token: string, now = Date.now()): { user: Customer; expiresAt: number } {
  const parts = token.split('.')
  if (parts.length !== 3) throw new Error('Некорректный токен')
  const encoded = parts[1]?.replace(/-/g, '+').replace(/_/g, '/') ?? ''
  const binary = atob(encoded.padEnd(Math.ceil(encoded.length / 4) * 4, '='))
  const claims = JSON.parse(new TextDecoder().decode(Uint8Array.from(binary, (letter) => letter.charCodeAt(0)))) as Record<string, unknown>
  if (claims.role !== 'ROLE_CUSTOMER' || typeof claims.name !== 'string' || !claims.name.trim() || typeof claims.user_id !== 'number' || !Number.isSafeInteger(claims.user_id) || claims.user_id <= 0 || typeof claims.exp !== 'number' || !Number.isFinite(claims.exp) || claims.exp * 1000 <= now) throw new Error('Сессия недействительна')
  return { user: { user_id: claims.user_id, name: claims.name }, expiresAt: claims.exp * 1000 }
}

export const useSessionStore = defineStore('customer-session', () => {
  const token = ref<string | null>(null)
  const user = ref<Customer | null>(null)
  const generation = ref(0)
  const expiresAt = ref(0)
  const isAuthenticated = computed(() => token.value !== null && user.value !== null)
  let expiryTimer: ReturnType<typeof setTimeout> | undefined
  function clearPrivate() {
    void queryClient.cancelQueries({ queryKey: ['private'] })
    queryClient.removeQueries({ queryKey: ['private'] })
    if (typeof window !== 'undefined') window.dispatchEvent(new Event('customer-session-change'))
  }
  function logout() {
    clearTimeout(expiryTimer)
    token.value = null; user.value = null; expiresAt.value = 0; generation.value += 1
    writeStorage('session', sessionKey, null)
    clearPrivate()
  }
  function login(response: TokenResponse) {
    const decoded = decodeCustomerToken(response.access_token)
    clearTimeout(expiryTimer)
    generation.value += 1; token.value = response.access_token; user.value = decoded.user; expiresAt.value = decoded.expiresAt
    writeStorage('session', sessionKey, response.access_token)
    clearPrivate()
    const remaining = Math.min(decoded.expiresAt - Date.now(), 2147483647)
    expiryTimer = setTimeout(() => ensureCurrent(), remaining)
  }
  function restore() {
    const saved = readStorage('session', sessionKey)
    if (!saved) return
    try { login({ access_token: saved, token_type: 'Bearer', expires_in: 1 }) } catch { logout() }
  }
  function ensureCurrent() {
    if (token.value && expiresAt.value <= Date.now()) logout()
    return isAuthenticated.value
  }
  function capture(): SessionContext | null {
    if (!ensureCurrent() || !user.value || !token.value) return null
    return { token: token.value, userId: user.value.user_id, generation: generation.value }
  }
  function matches(context: SessionContext) { return generation.value === context.generation && user.value?.user_id === context.userId && token.value === context.token }
  return { token, user, generation, expiresAt, isAuthenticated, login, logout, restore, ensureCurrent, capture, matches }
})
