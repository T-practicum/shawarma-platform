import { defineStore } from 'pinia'
import { onScopeDispose, ref, watch } from 'vue'
import { z } from 'zod'
import { sessionStorageKey, useSessionStore } from '../auth/session'
import { promoCodeFormatSchema, safeIdSchema } from '../../shared/api/models'

const markerSchema = z.discriminatedUnion('kind', [
  z
    .object({
      key: z.string(),
      kind: z.literal('create'),
      promoId: z.null(),
      code: promoCodeFormatSchema,
    })
    .strict(),
  z
    .object({
      key: z.string(),
      kind: z.literal('disable'),
      promoId: safeIdSchema,
      code: promoCodeFormatSchema,
    })
    .strict(),
])

export type PendingPromoCommand = z.infer<typeof markerSchema>
export const promoCommandStorageKey = `${sessionStorageKey}.pending-promos`

export const usePromoCommandState = defineStore('promo-commands', () => {
  const session = useSessionStore()
  const pending = ref<PendingPromoCommand[]>([])
  const busyKey = ref<string | null>(null)
  const checkingKey = ref<string | null>(null)
  const verified = ref<Record<string, { at: number; matchedPromoId: number | null }>>({})
  const retryAllowed = ref<string | null>(null)
  const message = ref('')
  const failure = ref('')
  const failureCode = ref<string | null>(null)
  const listScroll = ref(0)

  function persist() {
    try {
      if (pending.value.length) {
        sessionStorage.setItem(
          promoCommandStorageKey,
          JSON.stringify({
            token: session.token,
            placeId: session.employee?.place_id,
            pending: pending.value,
          }),
        )
      } else {
        sessionStorage.removeItem(promoCommandStorageKey)
      }
    } catch {
      /* In-memory recovery still works if storage is unavailable. */
    }
  }

  function remember(command: PendingPromoCommand) {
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
    const saved = sessionStorage.getItem(promoCommandStorageKey)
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
      ) {
        throw new Error('Another session')
      }
      const keys = new Set<string>()
      for (const command of marker.pending) {
        const expected =
          command.kind === 'create' ? `create:${command.code}` : `disable:${command.promoId}`
        if (command.key !== expected || keys.has(command.key)) {
          throw new Error('Invalid marker')
        }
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

  if (typeof window !== 'undefined') {
    const beforeUnload = (event: BeforeUnloadEvent) => {
      if (busyKey.value === null) return
      event.preventDefault()
      event.returnValue = ''
    }
    window.addEventListener('beforeunload', beforeUnload)
    onScopeDispose(() => window.removeEventListener('beforeunload', beforeUnload))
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
  }
})
