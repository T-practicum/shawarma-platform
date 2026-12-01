<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { useRoute } from 'vue-router'
import { useInfiniteQuery, useQuery } from '@tanstack/vue-query'
import { ArrowLeft, LoaderCircle, Star } from '@lucide/vue'
import { useSessionStore } from '@/modules/auth/session'
import { api, ApiError, errorMessage } from '@/shared/api/client'
import { placeReviewsKey } from '@/shared/api/cache'
import { routeId } from '@/shared/lib/navigation'
import { formatDate } from '@/shared/lib/time'
import StatePanel from '@/shared/ui/StatePanel.vue'

const route = useRoute()
const session = useSessionStore()
const placeId = computed(() => routeId(route.params.placeId))
const reviewsKey = computed(() => placeReviewsKey(session.user?.user_id, session.generation, placeId.value))
const reviewList = ref<HTMLOListElement>()

const place = useQuery({
  queryKey: computed(() => ['place', placeId.value] as const),
  queryFn: ({ queryKey: [, id], signal }) => api.getPlace(id!, signal),
  enabled: computed(() => placeId.value !== null),
  staleTime: 20_000,
})
const reviews = useInfiniteQuery({
  queryKey: reviewsKey,
  queryFn: ({ queryKey: [, , , , id], pageParam, signal }) => api.getPlaceReviews(id!, { cursor: pageParam ?? undefined }, signal),
  initialPageParam: null as string | null,
  getNextPageParam: (page) => page.next_cursor ?? undefined,
  enabled: computed(() => session.isAuthenticated && placeId.value !== null),
})

function placeNotFound(error: unknown) {
  return error instanceof ApiError && error.kind === 'http' && error.status === 404 && error.code === 'RESOURCE_NOT_FOUND'
}
const missing = computed(() => placeId.value === null || placeNotFound(place.error.value) ||
  (reviews.isError.value && !reviews.data.value && placeNotFound(reviews.error.value)))
const menuLink = computed(() => missing.value ? '/' : { path: `/places/${placeId.value}`, query: { category: route.query.category } })
const items = computed(() => reviews.data.value?.pages.flatMap(page => page.items) ?? [])

async function loadMore(event: MouseEvent) {
  const button = event.currentTarget as HTMLButtonElement
  const key = reviewsKey.value
  const count = items.value.length
  const result = await reviews.fetchNextPage({ cancelRefetch: false })
  if (!result.isSuccess) return
  await nextTick()
  if (key !== reviewsKey.value || items.value.length <= count) return
  if (document.activeElement === button || (!button.isConnected && document.activeElement === document.body)) {
    const firstNewReview = reviewList.value?.children.item(count)
    if (firstNewReview instanceof HTMLElement) firstNewReview.focus()
  }
}
</script>

<template>
  <main id="main-content" class="page place-reviews">
    <RouterLink :to="menuLink" class="back-link"><ArrowLeft :size="18" aria-hidden="true" />{{ missing ? 'Все точки' : 'К меню' }}</RouterLink>
    <header class="page-heading">
      <div class="page-heading__copy">
        <h1>Отзывы о точке</h1>
        <p v-if="place.data.value && !missing">{{ place.data.value.name }}</p>
      </div>
    </header>
    <StatePanel v-if="missing" title="Точка не найдена" message="Проверьте ссылку или выберите другую точку." />
    <template v-else-if="session.isAuthenticated">
      <StatePanel v-if="reviews.isPending.value" title="Загружаем отзывы" kind="loading" />
      <StatePanel v-else-if="reviews.isError.value && !reviews.data.value" title="Не удалось загрузить отзывы" :message="errorMessage(reviews.error.value)" kind="error" action-label="Попробовать ещё раз" @action="reviews.refetch()" />
      <template v-else>
        <div v-if="reviews.isRefetchError.value" class="notice notice--warning" role="status">
          <div class="notice__copy"><p>Не удалось обновить отзывы.</p><button type="button" class="text-link" :disabled="reviews.isFetching.value" @click="reviews.refetch()">Попробовать ещё раз</button></div>
        </div>
        <StatePanel v-if="!items.length" title="У этой точки пока нет отзывов" />
        <ol v-else ref="reviewList" class="place-reviews__list" role="list" aria-label="Отзывы покупателей">
          <li v-for="(review, index) in items" :key="index" class="surface place-review-card" tabindex="-1">
            <div class="place-review-card__meta">
              <div class="place-review-card__rating">
                <span class="place-review-card__stars" aria-hidden="true"><Star v-for="star in 5" :key="star" :size="16" :class="{ 'place-review-card__star--filled': star <= review.rating }" /></span>
                <strong>{{ review.rating }} из 5</strong>
              </div>
              <time class="small muted" :datetime="review.created_at">{{ formatDate(review.created_at) }}</time>
            </div>
            <p v-if="review.comment" class="place-review-card__comment">{{ review.comment }}</p>
          </li>
        </ol>
        <div v-if="reviews.hasNextPage.value" class="place-reviews__pagination">
          <p v-if="reviews.isFetchNextPageError.value" class="notice notice--warning" role="status">Не удалось загрузить следующие отзывы. {{ errorMessage(reviews.error.value) }}</p>
          <button type="button" class="button button--secondary" :disabled="reviews.isFetching.value" :aria-busy="reviews.isFetchingNextPage.value" @click="loadMore">
            <LoaderCircle v-if="reviews.isFetchingNextPage.value" class="spin" :size="18" aria-hidden="true" />
            {{ reviews.isFetchingNextPage.value ? 'Загружаем…' : reviews.isFetchNextPageError.value ? 'Повторить загрузку' : 'Показать ещё' }}
          </button>
        </div>
      </template>
    </template>
  </main>
</template>

<style scoped>
.place-reviews { max-width: 840px; }
.place-reviews .page-heading { overflow-wrap: anywhere; }
.place-reviews__list { display: grid; gap: 12px; padding: 0; margin: 0; list-style: none; }
.place-review-card { display: grid; gap: 12px; min-width: 0; padding: 20px 24px; }
.place-review-card__meta { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px 16px; }
.place-review-card__rating { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 8px; padding: 6px 10px; border-radius: 10px; background: var(--color-accent-soft); font-size: 14px; }
.place-review-card__stars { display: flex; gap: 2px; color: var(--color-border-strong); }
.place-review-card__star--filled { color: var(--color-warning); fill: var(--color-accent); }
.place-review-card__comment { white-space: pre-wrap; overflow-wrap: anywhere; }
.place-reviews__pagination { margin-top: 20px; }
@media (max-width: 460px) {
  .place-review-card { padding: 16px; }
  .place-reviews__pagination .button { width: 100%; }
}
</style>
