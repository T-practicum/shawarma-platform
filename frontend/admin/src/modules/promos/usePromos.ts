import { computed } from 'vue'
import { useInfiniteQuery } from '@tanstack/vue-query'
import { useSessionStore } from '../auth/session'
import { getPlacePromoCodes } from '../../shared/api/operations'
import { createPollingInterval } from '../../app/query'
import { usePromoCommandState } from './commandState'

export const PROMO_PAGE_SIZE = 20

export function promoQueryKey(session: ReturnType<typeof useSessionStore>) {
  return [
    'session',
    session.generation,
    'management',
    session.accessGeneration,
    session.employee?.place_id,
    'promos',
  ] as const
}

export function usePromos() {
  const session = useSessionStore()
  const commands = usePromoCommandState()
  const query = useInfiniteQuery({
    queryKey: computed(() => promoQueryKey(session)),
    enabled: computed(() => session.canManage && !commands.busyKey && !commands.checkingKey),
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam, signal }) =>
      getPlacePromoCodes(
        session.employee!.place_id,
        { limit: PROMO_PAGE_SIZE, ...(pageParam ? { cursor: pageParam } : {}) },
        signal,
      ),
    getNextPageParam: (lastPage) => lastPage.next_cursor ?? undefined,
    refetchInterval: createPollingInterval(30_000),
    refetchIntervalInBackground: false,
  })

  const items = computed(() => query.data.value?.pages.flatMap((page) => page.items) ?? [])

  return {
    ...query,
    items,
  }
}
