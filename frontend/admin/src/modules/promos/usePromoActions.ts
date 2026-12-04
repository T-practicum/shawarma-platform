import { type InfiniteData, useQueryClient } from '@tanstack/vue-query'
import { useSessionStore } from '../auth/session'
import {
  createPlacePromoCode,
  disablePlacePromoCode,
  getPlacePromoCodes,
} from '../../shared/api/operations'
import { ApiError, errorMessage } from '../../shared/api/errors'
import type {
  PlacePromoCode,
  PlacePromoCodesPage,
  PromoCodeCreate,
  PromoCodeCreated,
} from '../../shared/api/models'
import { usePromoCommandState, type PendingPromoCommand } from './commandState'
import { PROMO_PAGE_SIZE, promoQueryKey } from './usePromos'

export function usePromoActions() {
  const session = useSessionStore()
  const cache = useQueryClient()
  const state = usePromoCommandState()

  const capture = () => ({
    generation: session.generation,
    access: session.accessGeneration,
    placeId: session.employee!.place_id,
    key: promoQueryKey(session),
  })

  const current = (scope: ReturnType<typeof capture>) =>
    session.canManage &&
    scope.generation === session.generation &&
    scope.access === session.accessGeneration

  async function findPromoInList(
    scope: ReturnType<typeof capture>,
    predicate: (promo: PlacePromoCode) => boolean,
  ): Promise<{ matched: PlacePromoCode | null; firstPage: PlacePromoCodesPage }> {
    let cursor: string | undefined
    let firstPage: PlacePromoCodesPage | null = null
    // Check up to 10 pages (1000 items) during reconciliation to stay bounded.
    for (let pageIndex = 0; pageIndex < 10; pageIndex += 1) {
      const page = await getPlacePromoCodes(scope.placeId, {
        limit: 100,
        ...(cursor ? { cursor } : {}),
      })
      if (!current(scope)) throw new ApiError('Session changed', { kind: 'session-changed' })
      if (pageIndex === 0) firstPage = page
      const matched = page.items.find(predicate)
      if (matched) return { matched, firstPage: firstPage! }
      if (!page.next_cursor) break
      cursor = page.next_cursor
    }
    return { matched: null, firstPage: firstPage! }
  }

  async function refreshFirstPage(scope: ReturnType<typeof capture>) {
    const firstPage = await getPlacePromoCodes(scope.placeId, { limit: PROMO_PAGE_SIZE })
    if (!current(scope)) throw new ApiError('Session changed', { kind: 'session-changed' })
    await cache.cancelQueries({ queryKey: scope.key })
    if (!current(scope)) throw new ApiError('Session changed', { kind: 'session-changed' })
    cache.setQueryData<InfiniteData<PlacePromoCodesPage, string | undefined>>(scope.key, {
      pages: [firstPage],
      pageParams: [undefined],
    })
    return firstPage
  }

  function markDisabledInCache(scope: ReturnType<typeof capture>, promoId: number) {
    const nowIso = new Date().toISOString()
    const previous =
      cache.getQueryState<InfiniteData<PlacePromoCodesPage, string | undefined>>(scope.key)
    cache.setQueryData<InfiniteData<PlacePromoCodesPage, string | undefined>>(
      scope.key,
      (existing) => {
        if (!existing) return existing
        return {
          ...existing,
          pages: existing.pages.map((page) => ({
            ...page,
            items: page.items.map((item) =>
              item.promo_code_id === promoId && item.disabled_at === null
                ? { ...item, disabled_at: nowIso }
                : item,
            ),
          })),
        }
      },
      { updatedAt: previous?.dataUpdatedAt ?? 0 },
    )
    void cache.invalidateQueries({ queryKey: scope.key })
  }

  function begin(key: string, kind: PendingPromoCommand['kind']) {
    if (!session.canManage || state.busyKey || state.checkingKey || !navigator.onLine) return false
    const pending = state.pending.find((item) => item.key === key)
    if (pending && (state.retryAllowed !== key || pending.kind !== kind)) return false
    state.busyKey = key
    state.message = ''
    state.failure = ''
    state.failureCode = null
    return true
  }

  async function verify(command: PendingPromoCommand) {
    if (!session.canManage || state.checkingKey) return
    const scope = capture()
    state.checkingKey = command.key
    state.failure = ''
    state.failureCode = null
    try {
      const { matched, firstPage } = await findPromoInList(scope, (item) =>
        command.kind === 'create'
          ? item.code === command.code
          : item.promo_code_id === command.promoId,
      )
      await cache.cancelQueries({ queryKey: scope.key })
      if (!current(scope)) throw new ApiError('Session changed', { kind: 'session-changed' })
      cache.setQueryData<InfiniteData<PlacePromoCodesPage, string | undefined>>(scope.key, {
        pages: [firstPage],
        pageParams: [undefined],
      })
      if (!state.pending.some((item) => item.key === command.key)) return

      state.verified[command.key] = {
        at: Date.now(),
        matchedPromoId: matched?.promo_code_id ?? null,
      }

      if (command.kind === 'create') {
        if (matched) {
          state.clear(command.key)
          state.message = `Промокод «${matched.code}» уже есть в списке точки.`
        } else {
          state.message = `Промокод «${command.code}» не найден в списке точки. Если уверены, что он не создался, можно повторить отправку.`
        }
      } else if (matched?.disabled_at !== null && matched?.disabled_at !== undefined) {
        state.clear(command.key)
        state.message = `Промокод «${matched.code}» отключён.`
      } else {
        state.message =
          'Получены актуальные данные. Отключение промокода не подтверждено; автоматического повтора не будет.'
      }
    } catch (error) {
      if (current(scope)) state.failure = errorMessage(error, 'promo')
    } finally {
      if (current(scope)) state.checkingKey = null
    }
  }

  async function handleFailure(
    error: unknown,
    command: PendingPromoCommand,
    scope: ReturnType<typeof capture>,
    sent: boolean,
    previous?: PendingPromoCommand,
  ) {
    if (!current(scope)) return
    if (sent && error instanceof ApiError && error.outcomeUnknown) {
      state.failure = errorMessage(error, 'promo')
      await verify(command)
    } else {
      if (sent) {
        if (previous) state.remember(previous)
        else state.clear(command.key)
      }
      state.failure = errorMessage(error, 'promo')
      state.failureCode = error instanceof ApiError ? error.code : null
    }
  }

  async function create(body: PromoCodeCreate): Promise<PromoCodeCreated | null> {
    const normalizedCode = body.code.trim().toUpperCase()
    const command: PendingPromoCommand = {
      key: `create:${normalizedCode}`,
      kind: 'create',
      promoId: null,
      code: normalizedCode,
    }
    const previous = state.pending.find((item) => item.key === command.key)
    if (
      state.pending.some((item) => item.kind === 'create' && item.key !== command.key) ||
      !begin(command.key, 'create')
    ) {
      return null
    }
    const scope = capture()
    let sent = false
    try {
      await cache.cancelQueries({ queryKey: scope.key })
      await refreshFirstPage(scope)
      if (!current(scope)) return null
      state.remember(command)
      sent = true
      const created = await createPlacePromoCode(scope.placeId, body)
      if (!current(scope)) return null
      state.clear(command.key)
      void cache.invalidateQueries({ queryKey: scope.key })
      state.message = `Промокод «${created.code}» создан.`
      return created
    } catch (error) {
      await handleFailure(error, command, scope, sent, previous)
      return null
    } finally {
      if (current(scope)) state.busyKey = null
    }
  }

  async function disable(promo: PlacePromoCode): Promise<boolean> {
    const command: PendingPromoCommand = {
      key: `disable:${promo.promo_code_id}`,
      kind: 'disable',
      promoId: promo.promo_code_id,
      code: promo.code,
    }
    const previous = state.pending.find((item) => item.key === command.key)
    if (!begin(command.key, 'disable')) return false
    const scope = capture()
    let sent = false
    try {
      await cache.cancelQueries({ queryKey: scope.key })
      state.remember(command)
      sent = true
      await disablePlacePromoCode(scope.placeId, promo.promo_code_id)
      if (!current(scope)) return false
      state.clear(command.key)
      markDisabledInCache(scope, promo.promo_code_id)
      state.message = `Промокод «${promo.code}» отключён.`
      return true
    } catch (error) {
      await handleFailure(error, command, scope, sent, previous)
      return false
    } finally {
      if (current(scope)) state.busyKey = null
    }
  }

  function acknowledge(command: PendingPromoCommand) {
    if (!session.canManage || state.busyKey || state.checkingKey) return
    const checked = state.verified[command.key]
    if (!checked || Date.now() - checked.at > 30_000) return
    if (command.kind === 'create' && checked.matchedPromoId === null) {
      state.retryAllowed = command.key
      state.message = 'Повторная отправка разрешена. Проверьте форму и отправьте снова.'
    } else {
      state.clear(command.key)
      state.message = ''
    }
  }

  return {
    state,
    create,
    disable,
    verify,
    acknowledge,
  }
}
