import { defineStore } from 'pinia'
import { onScopeDispose, ref, watch } from 'vue'
import { z } from 'zod'
import { sessionStorageKey, useSessionStore } from '../auth/session'
import {
  menuCategorySchema,
  modifierTypeSchema,
  safeIdSchema,
} from '../../shared/api/models'

const itemDesiredSchema = z
  .object({
    name: z.string().optional(),
    description: z.string().nullable().optional(),
    base_price: z.number().optional(),
    category: menuCategorySchema.optional(),
    cooking_time: z.number().int().optional(),
    is_archived: z.boolean().optional(),
  })
  .strict()

const modifierDesiredSchema = z
  .object({
    name: z.string().optional(),
    type: modifierTypeSchema.optional(),
    price: z.number().optional(),
  })
  .strict()

const markerSchema = z.discriminatedUnion('kind', [
  z
    .object({
      key: z.string(),
      kind: z.literal('create-item'),
      itemId: z.null(),
      modifierId: z.null(),
      desired: itemDesiredSchema,
    })
    .strict(),
  z
    .object({
      key: z.string(),
      kind: z.literal('update-item'),
      itemId: safeIdSchema,
      modifierId: z.null(),
      desired: itemDesiredSchema,
    })
    .strict(),
  z
    .object({
      key: z.string(),
      kind: z.literal('create-modifier'),
      itemId: safeIdSchema,
      modifierId: z.null(),
      desired: modifierDesiredSchema,
    })
    .strict(),
  z
    .object({
      key: z.string(),
      kind: z.literal('update-modifier'),
      itemId: safeIdSchema,
      modifierId: safeIdSchema,
      desired: modifierDesiredSchema,
    })
    .strict(),
])

export type PendingMenuCommand = z.infer<typeof markerSchema>
export const menuCommandStorageKey = `${sessionStorageKey}.pending-menu`

export const useMenuCommandState = defineStore('menu-commands', () => {
  const session = useSessionStore()
  const pending = ref<PendingMenuCommand[]>([])
  const busyKey = ref<string | null>(null)
  const checkingKey = ref<string | null>(null)
  const verified = ref<
    Record<string, { at: number; matchedItemId: number | null; matchedModifierId: number | null }>
  >({})
  const retryAllowed = ref<string | null>(null)
  const message = ref('')
  const failure = ref('')
  const listScroll = ref(0)

  function persist() {
    try {
      if (pending.value.length) {
        sessionStorage.setItem(
          menuCommandStorageKey,
          JSON.stringify({
            token: session.token,
            placeId: session.employee?.place_id,
            pending: pending.value,
          }),
        )
      } else {
        sessionStorage.removeItem(menuCommandStorageKey)
      }
    } catch {
      /* In-memory recovery still works if storage is unavailable. */
    }
  }

  function remember(command: PendingMenuCommand) {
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
    listScroll.value = 0
    persist()
  }

  try {
    const saved = sessionStorage.getItem(menuCommandStorageKey)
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
          command.kind === 'create-item'
            ? 'create-item'
            : command.kind === 'update-item'
              ? `item:${command.itemId}`
              : command.kind === 'create-modifier'
                ? `create-modifier:${command.itemId}`
                : `modifier:${command.itemId}:${command.modifierId}`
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

  const beforeUnload = (event: BeforeUnloadEvent) => {
    if (busyKey.value === null) return
    event.preventDefault()
    event.returnValue = ''
  }
  window.addEventListener('beforeunload', beforeUnload)
  onScopeDispose(() => window.removeEventListener('beforeunload', beforeUnload))

  return {
    pending,
    busyKey,
    checkingKey,
    verified,
    retryAllowed,
    message,
    failure,
    listScroll,
    remember,
    clear,
  }
})
