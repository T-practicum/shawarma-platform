import { defineStore } from 'pinia'
import { onScopeDispose, ref, watch } from 'vue'
import { z } from 'zod'
import { sessionStorageKey, useSessionStore } from '../auth/session'
import { safeIdSchema } from '../../shared/api/models'
import type { PublicEmployeeChange } from './employeeForm'

const changeSchema = z
  .object({
    full_name: z.string().optional(),
    role: z.enum(['COOK', 'MANAGER']).optional(),
    is_active: z.boolean().optional(),
  })
  .strict()
const markerSchema = z
  .object({
    key: z.string(),
    kind: z.enum(['create', 'update', 'password']),
    employeeId: safeIdSchema.nullable(),
    username: z.string(),
    desired: changeSchema,
  })
  .strict()
export type PendingEmployeeCommand = z.infer<typeof markerSchema>
export const employeeCommandStorageKey = `${sessionStorageKey}.pending-employees`

export const useEmployeeCommandState = defineStore('employee-commands', () => {
  const session = useSessionStore()
  const pending = ref<PendingEmployeeCommand[]>([])
  const busyKey = ref<string | null>(null)
  const checkingKey = ref<string | null>(null)
  const verified = ref<Record<string, { at: number; employeeId: number | null }>>({})
  const retryAllowed = ref<string | null>(null)
  const message = ref('')
  const failure = ref('')
  const failureCode = ref<string | null>(null)
  const listScroll = ref(0)

  function persist() {
    try {
      if (pending.value.length) {
        sessionStorage.setItem(
          employeeCommandStorageKey,
          JSON.stringify({
            token: session.token,
            placeId: session.employee?.place_id,
            pending: pending.value,
          }),
        )
      } else sessionStorage.removeItem(employeeCommandStorageKey)
    } catch {
      /* In-memory recovery still works if storage is unavailable. */
    }
  }

  function remember(command: PendingEmployeeCommand) {
    // Whitelist fields even for in-process callers, not just restored JSON.
    const safe = markerSchema.parse(command)
    pending.value = [...pending.value.filter((item) => item.key !== safe.key), safe]
    delete verified.value[safe.key]
    retryAllowed.value = null
    persist()
  }
  function clear(key: string) {
    pending.value = pending.value.filter((item) => item.key !== key)
    delete verified.value[key]
    if (retryAllowed.value === key) retryAllowed.value = null
    persist()
  }
  function reset() {
    pending.value = []
    busyKey.value = null
    checkingKey.value = null
    verified.value = {}
    retryAllowed.value = null
    message.value = ''
    failure.value = ''
    failureCode.value = null
    listScroll.value = 0
    persist()
  }
  try {
    const saved = sessionStorage.getItem(employeeCommandStorageKey)
    if (saved) {
      const marker = z
        .object({
          token: z.string(),
          placeId: safeIdSchema,
          pending: z.array(markerSchema).max(100),
        })
        .strict()
        .parse(JSON.parse(saved))
      if (
        !session.isAuthenticated ||
        marker.token !== session.token ||
        marker.placeId !== session.employee?.place_id
      )
        throw new Error('Another session')
      const keys = new Set<string>()
      for (const command of marker.pending) {
        const expected =
          command.kind === 'create'
            ? `create:${command.username}`
            : `employee:${command.employeeId}`
        if (
          command.key !== expected ||
          keys.has(command.key) ||
          (command.kind !== 'create' && command.employeeId === null)
        )
          throw new Error('Invalid marker')
        keys.add(command.key)
      }
      pending.value = marker.pending
    }
  } catch {
    reset()
  }

  watch(() => session.generation, reset, { flush: 'sync' })
  watch(
    () => session.canManage,
    (allowed, previous) => {
      if (previous && !allowed) reset()
    },
    { flush: 'sync' },
  )
  const beforeUnload = (event: BeforeUnloadEvent) => {
    if (busyKey.value === null) return
    event.preventDefault()
    event.returnValue = ''
  }
  window.addEventListener('beforeunload', beforeUnload)
  onScopeDispose(() => window.removeEventListener('beforeunload', beforeUnload))

  function createMarker(username: string, desired: PublicEmployeeChange): PendingEmployeeCommand {
    return { key: `create:${username}`, kind: 'create', employeeId: null, username, desired }
  }

  return {
    pending,
    busyKey,
    checkingKey,
    verified,
    retryAllowed,
    message,
    failure,
    failureCode,
    listScroll,
    remember,
    clear,
    createMarker,
  }
})
