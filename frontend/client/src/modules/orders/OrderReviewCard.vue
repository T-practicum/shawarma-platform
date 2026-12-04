<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useQueryClient, type InfiniteData } from '@tanstack/vue-query'
import { ArrowRight, LoaderCircle, Star } from '@lucide/vue'
import { useSessionStore, type SessionContext } from '@/modules/auth/session'
import { api, ApiError, errorMessage, REVIEW_COMMENT_LIMIT, reviewCommentSchema, type CompletedOrders, type Order, type OrderReview } from '@/shared/api'
import { completedOrdersKey, ordersKey, placeReviewsKey } from '@/shared/api/cache'
import { formatDate } from '@/shared/lib/time'

const props = defineProps<{ orderId: number; placeId: number; review: OrderReview | null }>()
type Draft = { rating: number; comment: string | null }
type Recovery = { kind: 'unknown'; draft: Draft } | { kind: 'conflict' }

const route = useRoute()
const session = useSessionStore()
const queryClient = useQueryClient()
const stars = [1, 2, 3, 4, 5]
const rating = ref<number | null>(null)
const comment = ref('')
const attempted = ref(false)
const activity = ref<'sending' | 'checking' | null>(null)
const recovery = ref<Recovery | null>(null)
const feedback = ref('')
const announcement = ref('')
const anchor = ref<HTMLElement | null>(null)
const heading = ref<HTMLHeadingElement | null>(null)
const ratingGroup = ref<HTMLFieldSetElement | null>(null)
const commentField = ref<HTMLTextAreaElement | null>(null)

const commentLength = computed(() => [...comment.value].length)
const commentError = computed(() => {
  if (commentLength.value > REVIEW_COMMENT_LIMIT) return `Сократите комментарий до ${REVIEW_COMMENT_LIMIT} символов.`
  if (!reviewCommentSchema.safeParse(comment.value).success) return 'Удалите неподдерживаемые символы из комментария.'
  return ''
})
const ratingError = computed(() => attempted.value && rating.value === null)
const locked = computed(() => activity.value !== null || recovery.value !== null)

watch([() => route.hash, anchor], async ([hash, element]) => {
  if (hash !== '#review' || !element) return
  await nextTick()
  if (route.hash !== '#review' || anchor.value !== element) return
  element.scrollIntoView?.({ block: 'start' })
  heading.value?.focus({ preventScroll: true })
}, { flush: 'post' })

async function cacheReview(review: OrderReview, context: SessionContext) {
  const overviewKey = ordersKey(context.userId, context.generation)
  const detailKey = [...overviewKey, props.orderId]
  const historyKey = completedOrdersKey(context.userId, context.generation)
  const reviewsKey = placeReviewsKey(context.userId, context.generation, props.placeId)
  // Discard reads that may have started before the server saved this review.
  await Promise.all([
    queryClient.cancelQueries({ queryKey: detailKey, exact: true }),
    queryClient.cancelQueries({ queryKey: overviewKey, exact: true }),
    queryClient.cancelQueries({ queryKey: historyKey }),
    queryClient.cancelQueries({ queryKey: reviewsKey, exact: true }),
  ])
  if (!session.matches(context)) return

  const update = <T extends { order_id: number; review?: OrderReview | null }>(order: T): T =>
    order.order_id === props.orderId ? { ...order, review } : order
  queryClient.setQueryData<Order>(detailKey, (order) => order && update(order))
  queryClient.setQueryData<Order[]>(overviewKey, (orders) => orders?.map(update))
  queryClient.setQueriesData<InfiniteData<CompletedOrders, string | null>>({ queryKey: historyKey }, (history) =>
    history && { ...history, pages: history.pages.map((page) => ({ ...page, items: page.items.map(update) })) })
  void queryClient.invalidateQueries({ queryKey: overviewKey, exact: true })
  void queryClient.invalidateQueries({ queryKey: historyKey })
  void queryClient.invalidateQueries({ queryKey: reviewsKey, exact: true })

  recovery.value = null
  announcement.value = 'Отзыв сохранён.'
  await nextTick()
  heading.value?.focus({ preventScroll: true })
}

async function reconcile(context: SessionContext) {
  const detailKey = [...ordersKey(context.userId, context.generation), props.orderId]
  activity.value = 'checking'
  feedback.value = ''
  try {
    await queryClient.cancelQueries({ queryKey: detailKey, exact: true })
    if (!session.matches(context)) return
    const order = await queryClient.fetchQuery({
      queryKey: detailKey,
      queryFn: ({ signal }) => {
        if (!session.matches(context)) throw new ApiError('Сессия изменилась', { kind: 'session-changed' })
        return api.getOrder(props.orderId, signal)
      },
      staleTime: 0,
      retry: false,
    })
    if (session.matches(context) && order.review) await cacheReview(order.review, context)
  } catch {
    // The draft and recovery action remain available if the check fails.
  } finally {
    if (session.matches(context)) {
      if (recovery.value?.kind === 'unknown') {
        feedback.value = 'Не удалось подтвердить отправку. Можно повторить её с той же оценкой и комментарием.'
      } else if (recovery.value?.kind === 'conflict') {
        feedback.value = 'Не удалось обновить сведения об отзыве. Проверьте заказ ещё раз.'
      }
      activity.value = null
    }
  }
}

function checkReview() {
  if (activity.value) return
  const context = session.capture()
  if (context) void reconcile(context)
}

async function submitReview() {
  if (props.review || activity.value || recovery.value?.kind === 'conflict') return
  let draft = recovery.value?.draft
  if (!draft) {
    attempted.value = true
    if (rating.value === null || commentError.value) {
      await nextTick()
      if (rating.value === null) ratingGroup.value?.querySelector('input')?.focus()
      else commentField.value?.focus()
      return
    }
    draft = { rating: rating.value, comment: comment.value || null }
  }

  const context = session.capture()
  if (!context) return
  activity.value = 'sending'
  feedback.value = ''
  try {
    const review = await api.submitOrderReview(props.orderId, draft, undefined, context)
    if (session.matches(context)) await cacheReview(review, context)
  } catch (cause) {
    if (!session.matches(context)) return
    if (cause instanceof ApiError && (cause.status === 404 || cause.code === 'ORDER_ALREADY_REVIEWED' || cause.code === 'ORDER_NOT_REVIEWABLE')) {
      recovery.value = { kind: 'conflict' }
      await reconcile(context)
    } else if (cause instanceof ApiError && cause.outcomeUnknown) {
      recovery.value = { kind: 'unknown', draft }
      await reconcile(context)
    } else {
      feedback.value = errorMessage(cause)
    }
  } finally {
    if (session.matches(context)) activity.value = null
  }
}
</script>

<template>
  <section id="review" ref="anchor" class="order-review surface" aria-labelledby="order-review-heading">
    <header class="order-review__header">
      <span class="order-review__icon"><Star :size="24" aria-hidden="true" /></span>
      <div>
        <h2 id="order-review-heading" ref="heading" tabindex="-1">{{ review ? 'Ваш отзыв' : 'Как вам заказ?' }}</h2>
        <time v-if="review" class="small muted" :datetime="review.created_at">{{ formatDate(review.created_at) }}</time>
        <p v-else class="small muted">Отзыв появится в списке точки без имени. Отправить его можно один раз.</p>
      </div>
    </header>
    <p class="sr-only" role="status">{{ announcement }}</p>
    <div v-if="review" class="order-review__saved">
      <div class="order-review__score">
        <span class="order-review__saved-stars" aria-hidden="true">
          <Star v-for="star in stars" :key="star" :size="22" :class="{ 'order-review__filled': star <= review.rating }" />
        </span>
        <strong>{{ review.rating }} из 5</strong>
      </div>
      <p v-if="review.comment" class="order-review__comment">{{ review.comment }}</p>
      <RouterLink :to="`/places/${placeId}/reviews`" class="button button--secondary order-review__place-link">
        Все отзывы о точке <ArrowRight :size="18" aria-hidden="true" />
      </RouterLink>
    </div>
    <form v-else class="order-review__form" novalidate :aria-busy="activity !== null" @submit.prevent="submitReview">
      <fieldset ref="ratingGroup" class="order-review__rating" :disabled="locked" :aria-describedby="ratingError ? 'order-review-rating-error' : undefined">
        <legend>Оценка</legend>
        <div class="order-review__stars">
          <label v-for="star in stars" :key="star" class="order-review__choice">
            <input v-model="rating" class="order-review__radio" type="radio" name="order-rating" required :value="star" :aria-label="`${star} из 5`" />
            <span class="order-review__star" :class="{ 'order-review__star--lit': rating !== null && star <= rating }" aria-hidden="true">
              <Star :size="24" :class="{ 'order-review__filled': rating !== null && star <= rating }" />
            </span>
          </label>
        </div>
        <p v-if="ratingError" id="order-review-rating-error" class="field-error">Выберите оценку от 1 до 5.</p>
      </fieldset>
      <div class="form-field">
        <label for="order-review-comment">Комментарий <span class="small muted">необязательно</span></label>
        <textarea
          id="order-review-comment"
          ref="commentField"
          v-model="comment"
          rows="3"
          :readonly="locked"
          :aria-invalid="commentError ? 'true' : undefined"
          :aria-describedby="commentError ? 'order-review-count order-review-comment-error' : 'order-review-count'"
          placeholder="Что понравилось? Что можно улучшить?"
        ></textarea>
        <p id="order-review-count" class="small muted order-review__count">{{ commentLength }} / {{ REVIEW_COMMENT_LIMIT }}</p>
        <p v-if="commentError" id="order-review-comment-error" class="field-error">{{ commentError }}</p>
      </div>
      <p v-if="feedback" class="notice order-review__feedback" :class="recovery ? 'notice--warning' : 'notice--error'" role="alert">{{ feedback }}</p>
      <div class="order-review__actions">
        <button v-if="recovery?.kind !== 'conflict'" type="submit" class="button button--primary" :disabled="activity !== null">
          <LoaderCircle v-if="activity === 'sending'" :size="18" class="spin" aria-hidden="true" />
          {{ activity === 'sending' ? 'Отправляем…' : recovery?.kind === 'unknown' ? 'Повторить отправку' : 'Отправить отзыв' }}
        </button>
        <button v-if="recovery" type="button" class="button button--secondary" :disabled="activity !== null" @click="checkReview">
          <LoaderCircle v-if="activity === 'checking'" :size="18" class="spin" aria-hidden="true" />
          {{ activity === 'checking' ? 'Проверяем…' : 'Проверить отзыв' }}
        </button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.order-review { padding: 28px 32px; display: grid; gap: 24px; }
.order-review__header { display: flex; align-items: center; gap: 16px; }
.order-review__header > div { min-width: 0; }
.order-review__header p, .order-review__header time { display: block; margin-top: 4px; }
.order-review__icon { display: grid; place-items: center; width: 52px; height: 52px; border-radius: 16px; flex-shrink: 0; color: var(--color-warning); background: var(--color-accent-soft); }
.order-review__form { display: grid; gap: 20px; }
.order-review__rating { padding: 0; margin: 0; border: 0; min-width: 0; }
.order-review__rating legend { padding: 0; margin-bottom: 8px; font-weight: 500; }
.order-review__rating .field-error { margin-top: 8px; }
.order-review__stars { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: clamp(4px, 1vw, 8px); width: min(100%, 272px); }
.order-review__choice { position: relative; cursor: pointer; }
.order-review__rating:disabled .order-review__choice { cursor: default; }
.order-review__radio { position: absolute; inset: 0; width: 100%; height: 100%; margin: 0; opacity: 0; cursor: inherit; }
.order-review__star { display: grid; place-items: center; min-height: 48px; border-radius: var(--radius-control); color: var(--color-border-strong); background: var(--color-surface-subtle); transition: background 140ms; }
.order-review__choice:hover .order-review__star, .order-review__star--lit { background: var(--color-accent-soft); }
.order-review__choice input:focus-visible + .order-review__star { outline: var(--focus-ring); outline-offset: 2px; }
.order-review__filled { color: var(--color-warning); fill: var(--color-accent); }
.order-review textarea { min-width: 0; width: 100%; min-height: 100px; padding: 12px 14px; border: 1px solid var(--color-border-strong); border-radius: var(--radius-control); color: var(--color-text); background: var(--color-surface); resize: vertical; }
.order-review textarea[readonly] { background: var(--color-surface-subtle); }
.order-review textarea[aria-invalid='true'] { border-color: var(--color-danger); }
.order-review label .muted { margin-left: 4px; font-weight: 400; }
.order-review__count { text-align: right; font-variant-numeric: tabular-nums; }
.order-review__feedback { margin-bottom: 0; }
.order-review__actions { display: flex; flex-wrap: wrap; gap: 8px; }
.order-review__actions .button { min-height: 52px; }
.order-review__saved { display: grid; gap: 12px; min-width: 0; }
.order-review__score { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 14px; }
.order-review__saved-stars { display: flex; gap: 4px; color: var(--color-border-strong); }
.order-review__comment { padding: 14px 16px; border-radius: var(--radius-control); background: var(--color-surface-subtle); white-space: pre-wrap; overflow-wrap: anywhere; }
.order-review__place-link { justify-self: start; }
@media (max-width: 900px) { .order-review { padding: 24px; gap: 20px; } }
@media (max-width: 460px) {
  .order-review__actions { display: grid; }
  .order-review__header { gap: 12px; }
  .order-review__icon { width: 44px; height: 44px; border-radius: 14px; }
}
</style>
