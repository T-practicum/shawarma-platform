import { reactive, ref, watch } from 'vue'
import { useQueryClient } from '@tanstack/vue-query'
import { useSessionStore } from '../auth/session'
import {
  createMenuItem,
  createMenuModifier,
  getManagedMenu,
  removeMenuItemPhoto,
  updateMenuItem,
  updateMenuModifier,
  uploadMenuItemPhoto,
} from '../../shared/api/operations'
import { ApiError, errorMessage } from '../../shared/api/errors'
import type {
  MenuItem,
  MenuItemCreate,
  MenuItemUpdate,
  MenuModifier,
  MenuModifierCreate,
  MenuModifierUpdate,
} from '../../shared/api/models'
import { useMenuCommandState, type PendingMenuCommand } from './commandState'
import {
  conflictingMenuItemFields,
  matchesMenuItemDesired,
  matchesMenuModifierDesired,
} from './menuForm'
import { menuQueryKey } from './useMenu'
import { stopListQueryKey } from '../stop-list/useStopList'

export function useMenuActions() {
  const session = useSessionStore()
  const cache = useQueryClient()
  const state = useMenuCommandState()
  const feedback = reactive({ message: '', failure: '' })

  const capture = () => ({
    generation: session.generation,
    access: session.accessGeneration,
    placeId: session.employee!.place_id,
    key: menuQueryKey(session),
  })

  const current = (scope: ReturnType<typeof capture>) =>
    session.canManage &&
    scope.generation === session.generation &&
    scope.access === session.accessGeneration

  async function read(scope: ReturnType<typeof capture>) {
    const items = await getManagedMenu(scope.placeId)
    if (!current(scope)) throw new ApiError('Session changed', { kind: 'session-changed' })
    await cache.cancelQueries({ queryKey: scope.key })
    if (!current(scope)) throw new ApiError('Session changed', { kind: 'session-changed' })
    cache.setQueryData(scope.key, items)
    return items
  }

  function invalidateMenus(scope: ReturnType<typeof capture>) {
    void cache.invalidateQueries({ queryKey: scope.key })
    void cache.invalidateQueries({ queryKey: stopListQueryKey(session) })
  }

  function applyItem(scope: ReturnType<typeof capture>, item: MenuItem) {
    const previous = cache.getQueryState<MenuItem[]>(scope.key)
    cache.setQueryData<MenuItem[]>(
      scope.key,
      (items) =>
        [...(items ?? []).filter((entry) => entry.id !== item.id), item].sort(
          (a, b) => a.id - b.id,
        ),
      { updatedAt: previous?.dataUpdatedAt ?? 0 },
    )
    invalidateMenus(scope)
  }

  function applyModifier(scope: ReturnType<typeof capture>, itemId: number, modifier: MenuModifier) {
    const previous = cache.getQueryState<MenuItem[]>(scope.key)
    cache.setQueryData<MenuItem[]>(
      scope.key,
      (items) =>
        (items ?? []).map((entry) =>
          entry.id !== itemId
            ? entry
            : {
                ...entry,
                modifiers: [
                  ...entry.modifiers.filter((existing) => existing.id !== modifier.id),
                  modifier,
                ].sort((a, b) => a.id - b.id),
              },
        ),
      { updatedAt: previous?.dataUpdatedAt ?? 0 },
    )
    invalidateMenus(scope)
  }

  function begin(key: string, kind: PendingMenuCommand['kind']) {
    if (!session.canManage || state.busyKey || state.checkingKey || !navigator.onLine) return false
    const pending = state.pending.find((item) => item.key === key)
    if (pending && (state.retryAllowed !== key || pending.kind !== kind)) return false
    state.busyKey = key
    feedback.message = ''
    feedback.failure = ''
    return true
  }

  async function verify(command: PendingMenuCommand) {
    if (!session.canManage || state.checkingKey) return
    const scope = capture()
    state.checkingKey = command.key
    feedback.failure = ''
    try {
      const items = await read(scope)
      if (!state.pending.some((item) => item.key === command.key)) return

      if (command.kind === 'create-item') {
        const matched = items.find((item) => matchesMenuItemDesired(item, command.desired))
        state.verified[command.key] = {
          at: Date.now(),
          matchedItemId: matched?.id ?? null,
          matchedModifierId: null,
        }
        feedback.message = matched
          ? `В меню уже есть блюдо «${matched.name}» с такими параметрами. Проверьте его карточку, чтобы не создать дубликат.`
          : 'Блюдо с такими параметрами в меню не найдено. Если вы уверены, что оно не создалось, можно повторить отправку.'
      } else if (command.kind === 'update-item') {
        const item = items.find((entry) => entry.id === command.itemId)
        state.verified[command.key] = {
          at: Date.now(),
          matchedItemId: item?.id ?? null,
          matchedModifierId: null,
        }
        if (item && matchesMenuItemDesired(item, command.desired)) {
          state.clear(command.key)
          feedback.message = 'Изменения блюда подтверждены.'
        } else {
          feedback.message =
            'Получены актуальные данные меню. Они не подтверждают результат предыдущей команды. Автоматического повтора не будет.'
        }
      } else if (command.kind === 'create-modifier') {
        const parent = items.find((entry) => entry.id === command.itemId)
        const matchedModifier = parent?.modifiers.find((mod) =>
          matchesMenuModifierDesired(mod, command.desired),
        )
        state.verified[command.key] = {
          at: Date.now(),
          matchedItemId: parent?.id ?? null,
          matchedModifierId: matchedModifier?.id ?? null,
        }
        feedback.message = matchedModifier
          ? `У блюда найден модификатор «${matchedModifier.name}» с такими же параметрами. Убедитесь, что он не добавится повторно.`
          : 'Такой модификатор у блюда не найден. При необходимости можно повторить добавление.'
      } else {
        const parent = items.find((entry) => entry.id === command.itemId)
        const matchedModifier = parent?.modifiers.find((mod) => mod.id === command.modifierId)
        state.verified[command.key] = {
          at: Date.now(),
          matchedItemId: parent?.id ?? null,
          matchedModifierId: matchedModifier?.id ?? null,
        }
        if (matchedModifier && matchesMenuModifierDesired(matchedModifier, command.desired)) {
          state.clear(command.key)
          feedback.message = 'Изменения модификатора подтверждены.'
        } else {
          feedback.message =
            'Получены актуальные данные модификатора. Они не подтверждают результат предыдущей команды. Автоматического повтора не будет.'
        }
      }
    } catch (error) {
      if (current(scope)) feedback.failure = errorMessage(error, 'menu')
    } finally {
      if (current(scope)) state.checkingKey = null
    }
  }

  async function handleFailure(
    error: unknown,
    command: PendingMenuCommand,
    scope: ReturnType<typeof capture>,
    sent: boolean,
    previous?: PendingMenuCommand,
    label?: string,
  ) {
    if (!current(scope)) return
    if (sent && error instanceof ApiError && error.outcomeUnknown) {
      invalidateMenus(scope)
      feedback.failure =
        label && command.kind === 'create-modifier'
          ? `Проверяем, добавлен ли модификатор «${label}».`
          : errorMessage(error, 'menu')
      await verify(command)
    } else {
      if (sent) {
        if (previous) state.remember(previous)
        else state.clear(command.key)
      }
      feedback.failure =
        label && command.kind === 'create-modifier'
          ? `Не удалось добавить «${label}». ${errorMessage(error, 'menu')}`
          : errorMessage(error, 'menu')
    }
  }

  async function createItem(body: MenuItemCreate): Promise<MenuItem | null> {
    const command: PendingMenuCommand = {
      key: 'create-item',
      kind: 'create-item',
      itemId: null,
      modifierId: null,
      desired: {
        name: body.name,
        description: body.description ?? null,
        base_price: body.base_price,
        category: body.category,
        cooking_time: body.cooking_time,
      },
    }
    const previous = state.pending.find((item) => item.key === command.key)
    if (!begin(command.key, 'create-item')) return null
    const scope = capture()
    let sent = false
    try {
      await cache.cancelQueries({ queryKey: scope.key })
      await read(scope)
      if (!current(scope)) return null
      state.remember(command)
      sent = true
      const created = await createMenuItem(scope.placeId, body)
      if (!current(scope)) return null
      state.clear(command.key)
      applyItem(scope, created)
      return created
    } catch (error) {
      await handleFailure(error, command, scope, sent, previous)
      return null
    } finally {
      if (current(scope)) state.busyKey = null
    }
  }

  async function updateItem(baseline: MenuItem, body: MenuItemUpdate): Promise<MenuItem | null> {
    const command: PendingMenuCommand = {
      key: `item:${baseline.id}`,
      kind: 'update-item',
      itemId: baseline.id,
      modifierId: null,
      desired: { ...body },
    }
    const previous = state.pending.find((item) => item.key === command.key)
    if (!begin(command.key, 'update-item')) return null
    const scope = capture()
    let sent = false
    try {
      await cache.cancelQueries({ queryKey: scope.key })
      const latest = (await read(scope)).find((item) => item.id === baseline.id)
      if (!latest) throw new ApiError('Блюдо больше не найдено в меню.', { kind: 'validation' })
      const conflicts = conflictingMenuItemFields(baseline, latest, body)
      if (conflicts.length) {
        throw new ApiError(
          `Другой менеджер изменил ${conflicts.join(', ')}. Сверьте актуальные данные; ваши изменения сохранены в форме.`,
          { kind: 'validation' },
        )
      }
      if (!current(scope)) return null
      state.remember(command)
      sent = true
      const updated = await updateMenuItem(scope.placeId, baseline.id, body)
      if (!current(scope)) return null
      state.clear(command.key)
      applyItem(scope, updated)
      feedback.message =
        body.is_archived === true
          ? 'Блюдо перенесено в архив.'
          : body.is_archived === false
            ? 'Блюдо восстановлено из архива.'
            : 'Изменения блюда сохранены.'
      return updated
    } catch (error) {
      await handleFailure(error, command, scope, sent, previous)
      return null
    } finally {
      if (current(scope)) state.busyKey = null
    }
  }

  async function addModifier(
    itemId: number,
    body: MenuModifierCreate,
  ): Promise<MenuModifier | null> {
    const command: PendingMenuCommand = {
      key: `create-modifier:${itemId}`,
      kind: 'create-modifier',
      itemId,
      modifierId: null,
      desired: {
        name: body.name,
        type: body.type,
        price: body.price,
      },
    }
    const previous = state.pending.find((entry) => entry.key === command.key)
    if (!begin(command.key, 'create-modifier')) return null
    const scope = capture()
    let sent = false
    try {
      await cache.cancelQueries({ queryKey: scope.key })
      const parent = (await read(scope)).find((entry) => entry.id === itemId)
      if (!parent) throw new ApiError('Блюдо больше не найдено в меню.', { kind: 'validation' })
      if (!current(scope)) return null
      state.remember(command)
      sent = true
      const created = await createMenuModifier(scope.placeId, itemId, body)
      if (!current(scope)) return null
      state.clear(command.key)
      applyModifier(scope, itemId, created)
      feedback.message = `Модификатор «${created.name}» добавлен.`
      return created
    } catch (error) {
      await handleFailure(error, command, scope, sent, previous, body.name)
      return null
    } finally {
      if (current(scope)) state.busyKey = null
    }
  }

  async function editModifier(
    itemId: number,
    baseline: MenuModifier,
    body: MenuModifierUpdate,
  ): Promise<MenuModifier | null> {
    const command: PendingMenuCommand = {
      key: `modifier:${itemId}:${baseline.id}`,
      kind: 'update-modifier',
      itemId,
      modifierId: baseline.id,
      desired: { ...body },
    }
    const previous = state.pending.find((entry) => entry.key === command.key)
    if (!begin(command.key, 'update-modifier')) return null
    const scope = capture()
    let sent = false
    try {
      await cache.cancelQueries({ queryKey: scope.key })
      const parent = (await read(scope)).find((entry) => entry.id === itemId)
      const latest = parent?.modifiers.find((mod) => mod.id === baseline.id)
      if (!parent || !latest)
        throw new ApiError('Модификатор больше не найден.', { kind: 'validation' })
      if (!current(scope)) return null
      state.remember(command)
      sent = true
      const updated = await updateMenuModifier(scope.placeId, itemId, baseline.id, body)
      if (!current(scope)) return null
      state.clear(command.key)
      applyModifier(scope, itemId, updated)
      feedback.message = `Модификатор «${updated.name}» обновлён.`
      return updated
    } catch (error) {
      await handleFailure(error, command, scope, sent, previous)
      return null
    } finally {
      if (current(scope)) state.busyKey = null
    }
  }

  function acknowledge(command: PendingMenuCommand) {
    const checked = state.verified[command.key]
    if (!checked || Date.now() - checked.at > 30_000 || !navigator.onLine || state.busyKey) return
    if (
      (command.kind === 'create-item' && checked.matchedItemId === null) ||
      (command.kind === 'create-modifier' && checked.matchedModifierId === null)
    ) {
      state.retryAllowed = command.key
      feedback.failure = ''
      feedback.message = 'Повторная отправка разблокирована. Проверьте поля перед сохранением.'
    } else {
      state.clear(command.key)
      feedback.failure = ''
      feedback.message = 'Состояние просмотрено. Следующее изменение выполните отдельно.'
    }
  }

  const photoBusy = ref(false)
  const photoError = ref('')
  const photoNotice = ref('')

  watch(
    () => [session.generation, session.accessGeneration] as const,
    () => {
      feedback.message = ''
      feedback.failure = ''
      photoBusy.value = false
      photoError.value = ''
      photoNotice.value = ''
    },
  )

  function patchItemPhoto(
    scope: ReturnType<typeof capture>,
    itemId: number,
    photo: MenuItem['photo'],
  ) {
    const previous = cache.getQueryState<MenuItem[]>(scope.key)
    cache.setQueryData<MenuItem[]>(
      scope.key,
      (items) => (items ?? []).map((entry) => (entry.id === itemId ? { ...entry, photo } : entry)),
      { updatedAt: previous?.dataUpdatedAt ?? 0 },
    )
    invalidateMenus(scope)
  }

  async function uploadPhoto(itemId: number, file: File): Promise<boolean> {
    if (photoBusy.value || !session.canManage || !navigator.onLine) return false
    const scope = capture()
    photoBusy.value = true
    photoError.value = ''
    photoNotice.value = ''
    try {
      const uploaded = await uploadMenuItemPhoto(scope.placeId, itemId, file)
      if (!current(scope)) return false
      patchItemPhoto(scope, itemId, {
        url: `/api/v1/media/${uploaded.photo_id}`,
        width: uploaded.width,
        height: uploaded.height,
      })
      photoNotice.value = 'Фотография блюда обновлена.'
      void read(scope).catch(() => undefined)
      return true
    } catch (error) {
      if (!current(scope)) return false
      photoError.value = errorMessage(error, 'photo')
      if (error instanceof ApiError && error.outcomeUnknown) {
        invalidateMenus(scope)
        void read(scope).catch(() => undefined)
      }
      return false
    } finally {
      if (current(scope)) photoBusy.value = false
    }
  }

  async function removePhoto(itemId: number): Promise<boolean> {
    if (photoBusy.value || !session.canManage || !navigator.onLine) return false
    const scope = capture()
    photoBusy.value = true
    photoError.value = ''
    photoNotice.value = ''
    try {
      await removeMenuItemPhoto(scope.placeId, itemId)
      if (!current(scope)) return false
      patchItemPhoto(scope, itemId, null)
      photoNotice.value = 'Фотография блюда удалена.'
      void read(scope).catch(() => undefined)
      return true
    } catch (error) {
      if (!current(scope)) return false
      photoError.value = errorMessage(error, 'photo')
      if (error instanceof ApiError && error.outcomeUnknown) {
        invalidateMenus(scope)
        void read(scope).catch(() => undefined)
      }
      return false
    } finally {
      if (current(scope)) photoBusy.value = false
    }
  }

  return {
    state,
    feedback,
    photoBusy,
    photoError,
    photoNotice,
    createItem,
    updateItem,
    addModifier,
    editModifier,
    uploadPhoto,
    removePhoto,
    verify,
    acknowledge,
  }
}
