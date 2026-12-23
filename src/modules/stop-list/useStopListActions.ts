import { onMounted, onUnmounted } from 'vue'
import { useQueryClient, type QueryKey } from '@tanstack/vue-query'
import { ApiError, errorMessage } from '../../shared/api/errors'
import type { MenuItem, StopListItem } from '../../shared/api/models'
import { getStopList, updateStopList } from '../../shared/api/operations'
import { useSessionStore } from '../auth/session'
import { menuQueryKey } from '../menu/useMenu'
import { useStopListCommandState } from './commandState'
import { stopListQueryKey } from './useStopList'

export function findPosition(items: MenuItem[], change: StopListItem) {
  for (const dish of items) {
    if (change.type === 'MENU_ITEM') {
      if (dish.id === change.id) return { name: dish.name, available: dish.is_available }
    } else {
      const option = dish.modifiers.find((mod) => mod.id === change.id)
      if (option)
        return {
          name: `${dish.name} · ${option.name}`,
          available: option.is_available,
          modifierType: option.type,
          parentId: dish.id,
        }
    }
  }
}

export function useStopListActions() {
  const session = useSessionStore()
  const cache = useQueryClient()
  const state = useStopListCommandState()

  function apply(key: QueryKey, change: StopListItem) {
    const previous = cache.getQueryState<MenuItem[]>(key)
    if (!previous?.data) return
    // A single flag says nothing about the freshness of the rest of the menu.
    const updated = previous.data.map((dish) => {
      if (change.type === 'MENU_ITEM')
        return dish.id === change.id ? { ...dish, is_available: change.is_available } : dish
      if (!dish.modifiers.some((mod) => mod.id === change.id)) return dish
      return {
        ...dish,
        modifiers: dish.modifiers.map((mod) =>
          mod.id === change.id ? { ...mod, is_available: change.is_available } : mod,
        ),
      }
    })
    cache.setQueryData(key, updated, { updatedAt: previous.dataUpdatedAt })
  }

  function read() {
    const placeId = session.employee!.place_id
    return cache.fetchQuery({
      queryKey: stopListQueryKey(session),
      // Unlike polling, a command belongs to the session. Leaving the page must
      // not abort its preflight or verification when the last observer unmounts.
      queryFn: () => getStopList(placeId),
      staleTime: 0,
      retry: false,
      networkMode: 'always',
    })
  }

  async function verify() {
    const pending = state.pending
    if (!pending || state.busy || state.checking || !session.isAuthenticated || !navigator.onLine)
      return
    const generation = session.generation
    state.checking = true
    state.canAcknowledge = false
    state.failure = ''
    try {
      // The write can commit after the first read. Only reads may be repeated.
      for (let attempt = 0; attempt < 3; attempt++) {
        if (attempt) await new Promise((resolve) => setTimeout(resolve, 1500 * attempt))
        if (generation !== session.generation || !navigator.onLine) return
        const items = await read()
        if (generation !== session.generation) return
        const position = findPosition(items, pending)
        if (!position || position.available === pending.is_available) {
          state.remember(null)
          state.message = position
            ? `Доступность «${position.name}» проверена. Показаны актуальные данные.`
            : 'Позиции больше нет в стоп-листе. Список обновлён.'
          void cache.invalidateQueries({ queryKey: menuQueryKey(session) })
          return
        }
      }
      state.canAcknowledge = true
    } catch (error) {
      if (generation === session.generation) state.failure = errorMessage(error, 'stop-list')
    } finally {
      if (generation === session.generation) state.checking = false
    }
  }

  function acknowledge() {
    if (!state.canAcknowledge || !state.pending || state.checking || !navigator.onLine) return
    const current = cache.getQueryState(stopListQueryKey(session))
    if (!current || current.status !== 'success' || Date.now() - current.dataUpdatedAt > 30_000) {
      void verify()
      return
    }
    state.remember(null)
    state.failure = ''
    state.message =
      'Показаны последние полученные данные. Повторный запрос на изменение не отправлен.'
  }

  async function change(command: StopListItem) {
    if (state.busy || state.pending || state.checking || !session.isAuthenticated) return
    const generation = session.generation
    const placeId = session.employee!.place_id
    const key = stopListQueryKey(session)
    const menuKey = menuQueryKey(session)
    const snapshot = cache.getQueryState<MenuItem[]>(key)
    state.failure = state.message = ''
    state.failureTarget = null
    if (
      !navigator.onLine ||
      snapshot?.status !== 'success' ||
      !snapshot.data ||
      Date.now() - snapshot.dataUpdatedAt > 30_000
    ) {
      state.failure = 'Обновите стоп-лист перед изменением доступности.'
      return
    }
    const original = findPosition(snapshot.data, command)
    if (!original || original.available === command.is_available) return
    state.busy = true
    let sent = false
    let refreshed = false
    try {
      await Promise.all([
        cache.cancelQueries({ queryKey: key }),
        cache.cancelQueries({ queryKey: menuKey }),
      ])
      if (generation !== session.generation) return
      // An archived dish can still be changed by POST. Check the visible selection first.
      const current = findPosition(await read(), command)
      if (generation !== session.generation) return
      if (
        !current ||
        current.name !== original.name ||
        current.modifierType !== original.modifierType ||
        current.parentId !== original.parentId
      ) {
        state.failure =
          'Позиция изменилась или больше недоступна в списке. Проверьте обновлённые данные.'
        return
      }
      if (current.available === command.is_available) {
        state.message = `Доступность «${current.name}» уже изменена. Список обновлён.`
        return
      }
      state.remember(command)
      sent = true
      const result = await updateStopList(placeId, [command])
      if (generation !== session.generation) return
      const confirmed = result.items[0]!
      if (session.canManage) apply(menuKey, confirmed)
      state.remember(null)
      // The write can succeed even if a concurrent edit archived or renamed the dish.
      const items = await read().catch(() => null)
      if (generation !== session.generation) return
      refreshed = items !== null
      if (items === null) {
        state.failure = 'Изменение сохранено. Не удалось обновить стоп-лист.'
      } else {
        const latest = findPosition(items, confirmed)
        if (!latest) state.message = 'Изменение сохранено. Позиции больше нет в стоп-листе.'
        else if (latest.available !== confirmed.is_available)
          state.message = 'Позиция снова изменилась. Показаны актуальные данные.'
        else
          state.message = latest.available
            ? `Позиция «${latest.name}» снова доступна.`
            : `«${latest.name}» в стоп-листе.`
      }
    } catch (error) {
      if (generation !== session.generation) return
      if (!sent || !(error instanceof ApiError && error.outcomeUnknown)) {
        state.remember(null)
        state.failureTarget = command
        state.failure = errorMessage(error, 'stop-list')
      }
    } finally {
      if (generation === session.generation) {
        void cache.invalidateQueries({ queryKey: menuQueryKey(session) })
        if (sent && !refreshed) void cache.invalidateQueries({ queryKey: key, refetchType: 'none' })
        state.busy = false
      }
    }
    if (state.pending) await verify()
  }

  onMounted(() => {
    if (!state.pending && !state.busy) {
      state.message = state.failure = ''
      state.failureTarget = null
    }
    void verify()
    window.addEventListener('online', verify)
  })
  onUnmounted(() => window.removeEventListener('online', verify))

  return { state, change, verify, acknowledge }
}
