import { defineStore } from 'pinia'
import { onScopeDispose, ref, watch } from 'vue'
import { z } from 'zod'
import {
  getSessionIdentity,
  matchesSessionIdentity,
  sessionIdentitySchema,
  sessionStorageKey,
  useSessionStore,
} from '../auth/session'
import {
  cancellationReasonSchema,
  kitchenOrderSchema,
  type KitchenOrder,
  type OrderStatusCommand,
} from '../../shared/api/models'
import { buildOrderStatusBody } from '../../shared/lib/orders'

export const pendingCommandStorageKey = `${sessionStorageKey}.pending-order`
const commandSchema = z.union([
  z.object({ status: z.enum(['COOKING', 'READY', 'COMPLETED']) }).strict(),
  z
    .object({
      status: z.literal('CANCELLED'),
      cancellation_reason: cancellationReasonSchema,
      cancellation_comment: z.string().nullable().optional(),
    })
    .strict(),
])
const markerSchema = sessionIdentitySchema.extend({
  order: kitchenOrderSchema,
  command: commandSchema,
})

/** Coordination state for one session, shared across kitchen and order routes. */
export const useKitchenCommandState = defineStore('kitchen-commands', () => {
  const session = useSessionStore()
  const message = ref('')
  const failure = ref('')
  const uncertain = ref<{ order: KitchenOrder; command: OrderStatusCommand } | null>(null)
  const checking = ref(false)
  const lastVerified = ref(0)
  const verificationCount = ref(0)
  const busyId = ref<number | null>(null)

  function clearPending() {
    try {
      sessionStorage.removeItem(pendingCommandStorageKey)
    } catch {
      /* Storage may be disabled. */
    }
  }

  function remember(order: KitchenOrder, command: OrderStatusCommand) {
    const identity = getSessionIdentity(session.employee)
    if (!identity) return
    try {
      sessionStorage.setItem(
        pendingCommandStorageKey,
        JSON.stringify({ ...identity, order, command }),
      )
    } catch {
      // beforeunload remains a fallback when session storage is unavailable.
    }
  }

  function reset() {
    message.value = ''
    failure.value = ''
    uncertain.value = null
    checking.value = false
    lastVerified.value = 0
    verificationCount.value = 0
    busyId.value = null
    clearPending()
  }

  try {
    const saved = sessionStorage.getItem(pendingCommandStorageKey)
    if (saved) {
      const marker = markerSchema.parse(JSON.parse(saved))
      if (
        !session.isAuthenticated ||
        !matchesSessionIdentity(marker, session.employee) ||
        marker.order.place_id !== session.employee?.place_id
      )
        throw new Error('Pending command belongs to another session')
      const order = marker.order as KitchenOrder
      const command = buildOrderStatusBody(order, marker.command as OrderStatusCommand)
      uncertain.value = { order, command }
      message.value = 'Проверим результат предыдущего действия. Повторять его пока не нужно.'
    }
  } catch {
    clearPending()
  }

  watch(() => session.generation, reset, { flush: 'sync' })

  const beforeUnload = (event: BeforeUnloadEvent) => {
    if (busyId.value === null && uncertain.value === null) return
    event.preventDefault()
    event.returnValue = ''
  }
  window.addEventListener('beforeunload', beforeUnload)
  onScopeDispose(() => window.removeEventListener('beforeunload', beforeUnload))

  return {
    message,
    failure,
    uncertain,
    checking,
    lastVerified,
    verificationCount,
    busyId,
    clearPending,
    remember,
  }
})
