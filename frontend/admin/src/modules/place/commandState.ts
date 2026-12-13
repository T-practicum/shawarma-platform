import { defineStore } from 'pinia'
import { onScopeDispose, ref, watch } from 'vue'
import { z } from 'zod'
import {
  placeCoordinatesSchema,
  safeIdSchema,
  type ManagedPlace,
} from '../../shared/api/models'
import {
  getSessionIdentity,
  matchesSessionIdentity,
  sessionIdentitySchema,
  sessionStorageKey,
  useSessionStore,
} from '../auth/session'

const time = z.string().regex(/^([01]\d|2[0-3]):[0-5]\d$/)
const commandSchema = z.discriminatedUnion('kind', [
  z
    .object({
      kind: z.literal('schedule'),
      patch: z
        .object({ opening_time: time.optional(), closing_time: time.optional() })
        .strict()
        .refine((value) => value.opening_time !== undefined || value.closing_time !== undefined)
        .transform((value) => ({
          ...(value.opening_time !== undefined ? { opening_time: value.opening_time } : {}),
          ...(value.closing_time !== undefined ? { closing_time: value.closing_time } : {}),
        })),
    })
    .strict(),
  z
    .object({
      kind: z.literal('coordinates'),
      coordinates: placeCoordinatesSchema,
      expected: placeCoordinatesSchema,
    })
    .strict(),
  z
    .object({
      kind: z.literal('pause'),
      minutes: z.number().int().positive().max(2147483647).nullable(),
    })
    .strict(),
  z.object({ kind: z.literal('resume') }).strict(),
])
const markerSchema = sessionIdentitySchema
  .extend({ placeId: safeIdSchema, command: commandSchema })
  .strict()
export type PlaceCommand = z.infer<typeof commandSchema>
export const pendingPlaceStorageKey = `${sessionStorageKey}.pending-place`

/** One unresolved command for the point, preserved when leaving its page. */
export const usePlaceCommandState = defineStore('place-commands', () => {
  const session = useSessionStore()
  const pending = ref<PlaceCommand | null>(null)
  const busy = ref(false)
  const checking = ref(false)
  const message = ref('')
  const failure = ref('')
  const conflict = ref<ManagedPlace | null>(null)
  const coordinatesConflict = ref<ManagedPlace | null>(null)
  const lastVerified = ref(0)
  const verificationCount = ref(0)

  function clearPending() {
    pending.value = null
    try {
      sessionStorage.removeItem(pendingPlaceStorageKey)
    } catch {
      /* In-memory operation remains possible. */
    }
  }

  function remember(command: PlaceCommand) {
    pending.value = command
    lastVerified.value = 0
    verificationCount.value = 0
    const identity = getSessionIdentity(session.employee)
    if (!identity) return
    try {
      sessionStorage.setItem(
        pendingPlaceStorageKey,
        JSON.stringify({
          ...identity,
          command,
        }),
      )
    } catch {
      /* The beforeunload warning also protects unsaved verification. */
    }
  }

  function reset() {
    clearPending()
    busy.value = false
    checking.value = false
    message.value = ''
    failure.value = ''
    conflict.value = null
    coordinatesConflict.value = null
    lastVerified.value = 0
    verificationCount.value = 0
  }

  try {
    const saved = sessionStorage.getItem(pendingPlaceStorageKey)
    if (saved) {
      const marker = markerSchema.parse(JSON.parse(saved))
      if (!session.isAuthenticated || !matchesSessionIdentity(marker, session.employee))
        throw new Error('Pending place command belongs to another session')
      pending.value = marker.command
    }
  } catch {
    clearPending()
  }

  watch(() => session.generation, reset, { flush: 'sync' })
  watch(
    () => session.canManage,
    (allowed, wasAllowed) => {
      if (wasAllowed && !allowed) reset()
    },
    { flush: 'sync' },
  )
  const beforeUnload = (event: BeforeUnloadEvent) => {
    if (!busy.value && !pending.value) return
    event.preventDefault()
    event.returnValue = ''
  }
  window.addEventListener('beforeunload', beforeUnload)
  onScopeDispose(() => window.removeEventListener('beforeunload', beforeUnload))

  return {
    pending,
    busy,
    checking,
    message,
    failure,
    conflict,
    coordinatesConflict,
    lastVerified,
    verificationCount,
    clearPending,
    remember,
  }
})
