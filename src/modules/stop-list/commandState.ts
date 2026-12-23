import { defineStore } from 'pinia'
import { onScopeDispose, ref, watch } from 'vue'
import { stopListItemSchema, type StopListItem } from '../../shared/api/models'
import {
  getSessionIdentity,
  matchesSessionIdentity,
  sessionIdentitySchema,
  sessionStorageKey,
  useSessionStore,
} from '../auth/session'

export const stopListStorageKey = `${sessionStorageKey}.pending-stop-list`
const markerSchema = sessionIdentitySchema.extend({ command: stopListItemSchema }).strict()

/** Only the desired flag survives a reload. Recovery must never replay the POST. */
export const useStopListCommandState = defineStore('stop-list-commands', () => {
  const session = useSessionStore()
  const busy = ref(false)
  const checking = ref(false)
  const pending = ref<StopListItem | null>(null)
  const canAcknowledge = ref(false)
  const message = ref('')
  const failure = ref('')
  const failureTarget = ref<StopListItem | null>(null)

  function remember(command: StopListItem | null) {
    pending.value = command
    canAcknowledge.value = false
    const identity = getSessionIdentity(session.employee)
    try {
      if (command && identity)
        sessionStorage.setItem(stopListStorageKey, JSON.stringify({ ...identity, command }))
      else sessionStorage.removeItem(stopListStorageKey)
    } catch {
      // Private browsing may disable storage. Keep the marker in memory.
    }
  }

  try {
    const saved = sessionStorage.getItem(stopListStorageKey)
    if (saved) {
      const marker = markerSchema.parse(JSON.parse(saved))
      if (session.isAuthenticated && matchesSessionIdentity(marker, session.employee))
        pending.value = marker.command
      else remember(null)
    }
  } catch {
    remember(null)
  }

  watch(
    () => session.generation,
    () => {
      remember(null)
      busy.value = checking.value = false
      message.value = failure.value = ''
      failureTarget.value = null
    },
    { flush: 'sync' },
  )

  function beforeUnload(event: BeforeUnloadEvent) {
    if (!pending.value) return
    event.preventDefault()
    event.returnValue = ''
  }
  window.addEventListener('beforeunload', beforeUnload)
  onScopeDispose(() => window.removeEventListener('beforeunload', beforeUnload))

  return { busy, checking, pending, canAcknowledge, message, failure, failureTarget, remember }
})
