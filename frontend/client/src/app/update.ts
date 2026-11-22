import { ref } from 'vue'
import { useDraftStore } from '@/modules/catalog/draft'
import { useSessionStore } from '@/modules/auth/session'
import { inspectPendingAttempt } from '@/modules/checkout/marker'

export const updateAvailable = ref(false)
export const reloadError = ref<string | null>(null)
export function requestSafeReload(): boolean {
  reloadError.value = null
  const session = useSessionStore()
  if (session.user && inspectPendingAttempt(session.user.user_id).error) {
    reloadError.value = 'Не удалось прочитать состояние оформления. Страница не обновлена, чтобы сохранить текущий контекст. Попробуйте ещё раз.'
    return false
  }
  const draft = useDraftStore()
  if (draft.placeId !== null && draft.itemId !== null && !draft.persist()) {
    reloadError.value = 'Не удалось сохранить выбранные опции. Страница не обновлена. Проверьте доступность хранения данных в браузере и попробуйте ещё раз.'
    return false
  }
  window.location.reload()
  return true
}
window.addEventListener('vite:preloadError', (event) => { event.preventDefault(); updateAvailable.value = true })
