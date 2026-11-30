import { computed } from 'vue'
import { useIsMutating, useMutation, useQuery, useQueryClient } from '@tanstack/vue-query'
import { useSessionStore } from '@/modules/auth/session'
import { api, ApiError, errorMessage, type Place } from '@/shared/api'
import { favoritesKey } from '@/shared/api/cache'

type FavoritesKey = ReturnType<typeof favoritesKey>

export function useFavorites() {
  const session = useSessionStore()
  const cache = useQueryClient()
  const queryKey = computed(() => favoritesKey(session.user?.user_id, session.generation))
  function capture([, userId, generation]: FavoritesKey) {
    const context = session.capture()
    if (!context || context.userId !== userId || context.generation !== generation) {
      throw new ApiError('Сессия изменилась', { kind: 'session-changed' })
    }
    return context
  }
  const query = useQuery({
    queryKey,
    enabled: computed(() => session.isAuthenticated),
    refetchInterval: 60_000,
    queryFn: ({ signal, queryKey: key }) => api.listFavorites(signal, capture(key)),
  })
  const mutationKey = computed(() => [...queryKey.value, 'change'])
  const mutating = useIsMutating({ mutationKey, exact: true })
  const change = useMutation({
    mutationKey,
    networkMode: 'always',
    mutationFn: async ({ place, selected, key }: { place: Place; selected: boolean; key: FavoritesKey }) => {
      const context = capture(key)
      const filter = { queryKey: key, exact: true }
      try {
        if (selected) await api.addFavorite(place.id, context)
        else await api.removeFavorite(place.id, context)
      } catch (caught) {
        if (caught instanceof ApiError && caught.outcomeUnknown && session.matches(context)) {
          await cache.invalidateQueries({ ...filter, refetchType: 'all' })
        }
        throw caught
      }

      await cache.cancelQueries(filter)
      if (!session.matches(context)) return
      cache.setQueryData<Place[]>(key, previous => {
        if (!previous) return previous
        const other = previous.filter(item => item.id !== place.id)
        return selected ? [place, ...other] : other
      })
      void cache.invalidateQueries(filter)
    },
  })
  const ids = computed(() => query.data.value && new Set(query.data.value.map(place => place.id)))
  const locked = computed(() => !ids.value || query.isError.value || mutating.value > 0)
  const currentChange = computed(() => {
    const variables = change.variables.value
    return variables?.key[2] === session.generation ? variables : undefined
  })
  const savingId = computed(() => change.isPending.value ? currentChange.value?.place.id : undefined)
  const failure = computed(() => {
    const error = change.error.value
    const current = currentChange.value
    if (!error || !current) return undefined
    if (error instanceof ApiError && error.outcomeUnknown) {
      if (query.isSuccess.value && selected(current.place.id) === current.selected) return undefined
      return { placeId: current.place.id, message: 'Не удалось подтвердить изменение избранного. Попробуйте ещё раз.' }
    }
    const action = current.selected ? 'добавить точку в избранное' : 'удалить точку из избранного'
    return { placeId: current.place.id, message: `Не удалось ${action}. ${errorMessage(error)}` }
  })

  function selected(placeId: number) { return ids.value?.has(placeId) }
  async function toggle(place: Place) {
    if (!session.isAuthenticated || locked.value || cache.isMutating({ mutationKey: mutationKey.value, exact: true })) return
    try { await change.mutateAsync({ place, key: queryKey.value, selected: !selected(place.id) }) } catch { /* The page shows the mutation error. */ }
  }

  return { query, locked, savingId, failure, selected, toggle }
}
