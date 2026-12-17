<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { ArrowLeft, MapPin, Navigation, Check, RefreshCw, Clock3, ReceiptText } from '@lucide/vue'
import { api, ApiError, errorMessage } from '@/shared/api'
import { ordersKey } from '@/shared/api/cache'
import { formatMoney } from '@/shared/lib/money'
import { formatCoordinates, placeMapUrl } from '@/shared/lib/coordinates'
import { formatDate, formatTime } from '@/shared/lib/time'
import { routeId } from '@/shared/lib/navigation'
import { useSessionStore } from '@/modules/auth/session'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
import OrderReorderAction from './OrderReorderAction.vue'
import OrderReviewCard from './OrderReviewCard.vue'
import Notifications from '../miniapp/Notifications.vue'
import { provider } from '../miniapp/launch'
import { useOrderReorder } from './useOrderReorder'

const route = useRoute()
const session = useSessionStore()
const { addingOrderId, feedback: reorderFeedback, disabled: reorderDisabled, needsCartCheck, addOrderToCart } = useOrderReorder()
const id = computed(() => routeId(route.params.orderId))
const currentReorderFeedback = computed(() => reorderFeedback.value?.orderId === id.value ? reorderFeedback.value : null)
const announcement = ref('')
const order = useQuery({
  queryKey: computed(() => [...ordersKey(session.user?.user_id, session.generation), id.value]),
  queryFn: ({ signal }) => api.getOrder(id.value!, signal),
  enabled: computed(() => session.isAuthenticated && !!id.value),
  refetchInterval: (query) => query.state.error ? 30_000 : query.state.data && ['ACCEPTED', 'COOKING', 'READY'].includes(query.state.data.status) ? 10_000 : false,
})
const placeId = computed(() => order.data.value?.place_id)
const missing = computed(() => order.error.value instanceof ApiError && order.error.value.kind === 'http' && order.error.value.status === 404 && order.error.value.code === 'RESOURCE_NOT_FOUND')
const place = useQuery({ queryKey: computed(() => ['place', placeId.value]), queryFn: ({ signal }) => api.getPlace(placeId.value!, signal), enabled: computed(() => !!placeId.value) })
const copy: Record<string, { title: string; text: string }> = {
  CREATED: { title: 'Заказ создан', text: 'Проверяйте его состояние здесь.' },
  ACCEPTED: { title: 'Заказ принят', text: 'На точке увидели ваш заказ. Скоро начнут готовить.' },
  COOKING: { title: 'Готовим ваш заказ', text: 'Обновим состояние, когда всё будет готово.' },
  READY: { title: 'Можно забирать', text: 'Назовите номер заказа на кассе.' },
  COMPLETED: { title: 'Заказ выдан', text: 'Спасибо за заказ. Приятного аппетита!' },
  CANCELLED: { title: 'Заказ отменён', text: 'Этот заказ не нужно забирать.' },
}
const reasons: Record<string, string> = {
  OUT_OF_STOCK: 'Нужные ингредиенты закончились', KITCHEN_OVERLOADED: 'На точке высокая нагрузка', TECHNICAL_FAILURE: 'На точке возникла техническая проблема', CLIENT_CANCELLED: 'Заказ отменён по вашей просьбе', CLIENT_NO_SHOW: 'Заказ отменён: его не забрали',
}
const statusCopy = computed(() => copy[order.data.value?.status || 'ACCEPTED']!)
const readyForPickup = computed(() => order.data.value?.status === 'READY')
const step = computed(() => ({ CREATED: -1, ACCEPTED: 0, COOKING: 1, READY: 2, COMPLETED: 3, CANCELLED: -1 }[order.data.value?.status || 'ACCEPTED']))
watch(() => order.data.value?.status, (status, previous) => { if (status && previous && status !== previous) announcement.value = copy[status]?.title || 'Состояние заказа изменилось' })

function repeatOrder() {
  const current = order.data.value
  if (current?.status === 'COMPLETED') void addOrderToCart(current)
}
</script>

<template>
  <main id="main-content" class="page">
    <RouterLink to="/orders" class="back-link"><ArrowLeft :size="18" aria-hidden="true" />Все заказы</RouterLink>
    <p class="sr-only" role="status" aria-live="polite">{{ announcement }}</p>
    <StatePanel v-if="order.isPending.value && id" kind="loading" title="Загружаем заказ" />
    <StatePanel v-else-if="!id || missing" title="Заказ не найден" message="Проверьте ссылку или откройте список своих заказов."><RouterLink class="button button--primary" to="/orders">Открыть заказы</RouterLink></StatePanel>
    <StatePanel v-else-if="order.isError.value && !order.data.value" kind="error" title="Не удалось загрузить заказ" :message="errorMessage(order.error.value)" action-label="Попробовать ещё раз" @action="order.refetch()" />
    <template v-else-if="order.data.value">
      <div class="page-heading"><div class="page-heading__copy"><span class="eyebrow">{{ formatDate(order.data.value.created_at) }}</span><h1>Заказ №{{ order.data.value.order_id }}</h1></div><button class="icon-button" type="button" aria-label="Обновить состояние заказа" :disabled="order.isFetching.value" @click="order.refetch()"><RefreshCw :size="22" :class="{ spin: order.isFetching.value }" aria-hidden="true" /></button></div>
      <div v-if="order.isError.value" class="notice notice--warning" role="status">Данные не обновились. Показано последнее подтверждённое состояние.</div>
      <div class="order-layout">
        <div class="order-main">
          <section class="order-status surface" :class="{ 'order-status--cancelled': order.data.value.status === 'CANCELLED' }">
            <template v-if="!readyForPickup">
              <span class="order-status__icon"><Check v-if="order.data.value.status === 'COMPLETED'" :size="32" aria-hidden="true" /><Clock3 v-else :size="32" aria-hidden="true" /></span>
              <StatusBadge :status="order.data.value.status" /><h2>{{ statusCopy.title }}</h2><p class="muted">{{ statusCopy.text }}</p>
            </template>
            <ol v-if="step >= 0" class="order-steps" aria-label="Готовность заказа"><li v-for="(label,index) in ['Принят', 'Готовим', 'Можно забирать']" :key="label" :class="{ 'order-step--done': step >= index }" :aria-current="step === index ? 'step' : undefined"><span><Check v-if="step > index" :size="16" aria-hidden="true" /><template v-else>{{ index + 1 }}</template></span>{{ label }}</li></ol>
            <p v-if="order.data.value.cancellation_reason" class="cancellation-reason">{{ reasons[order.data.value.cancellation_reason] }}</p><p v-if="order.data.value.cancellation_comment" class="muted">{{ order.data.value.cancellation_comment }}</p>
            <p v-if="order.data.value.cancellation_reason === 'CLIENT_NO_SHOW'" class="small muted">После двух неявок за 30 дней новые заказы недоступны 72 часа. Если несколько заказов в одной точке были готовы в один день по времени Уфы, учитывается только первая неявка.</p>
            <p v-if="order.data.value.ready_at" class="small muted">Готов с {{ formatTime(order.data.value.ready_at) }}</p><p v-if="order.data.value.completed_at" class="small muted">Выдан {{ formatDate(order.data.value.completed_at) }}</p><p v-if="order.data.value.cancelled_at" class="small muted">Отменён {{ formatDate(order.data.value.cancelled_at) }}</p>
          </section>
          <Notifications v-if="provider && !['COMPLETED', 'CANCELLED'].includes(order.data.value.status)" :order-id="order.data.value.order_id" />
          <OrderReviewCard
            v-if="order.data.value.status === 'COMPLETED' && order.data.value.review !== undefined"
            :key="`${session.generation}:${order.data.value.order_id}`"
            :order-id="order.data.value.order_id"
            :place-id="order.data.value.place_id"
            :review="order.data.value.review"
          />
          <section class="order-items surface"><h2>Состав заказа</h2><article v-for="(item,index) in order.data.value.items" :key="index" class="order-item"><div><h3>{{ item.dish_name }} <span class="muted small">× {{ item.quantity }}</span></h3><p v-for="(modifier,mIndex) in item.modifiers_snapshot || []" :key="mIndex" class="muted small">{{ modifier.type === 'EXCLUSION' ? 'Без: ' : '+ ' }}{{ modifier.name }}<span v-if="modifier.price"> · {{ formatMoney(modifier.price) }}</span></p></div><strong class="money">{{ formatMoney(item.subtotal) }}</strong></article></section>
        </div>
        <aside class="order-pickup surface">
          <template v-if="readyForPickup">
            <h2 class="pickup-ready"><Check :size="22" aria-hidden="true" />{{ statusCopy.title }}</h2>
            <p class="small muted">{{ statusCopy.text }}</p>
          </template>
          <template v-else>
            <ReceiptText :size="24" aria-hidden="true" />
            <span class="eyebrow">Номер для получения</span>
          </template>
          <strong class="pickup-number">№{{ order.data.value.order_id }}</strong>
          <div class="pickup-address"><MapPin :size="20" aria-hidden="true" /><div v-if="place.data.value"><strong>{{ place.data.value.name }}</strong><p class="muted">{{ place.data.value.address }}</p><p class="small muted">{{ place.data.value.opening_time }}–{{ place.data.value.closing_time }}</p><a v-if="placeMapUrl(place.data.value.coordinates)" :href="placeMapUrl(place.data.value.coordinates)!" target="_blank" rel="noopener noreferrer" class="map-link" :title="formatCoordinates(place.data.value.coordinates) ?? undefined"><Navigation :size="16" aria-hidden="true" /><span>На карте</span></a></div><div v-else><p class="muted">{{ place.isPending.value ? 'Загружаем адрес…' : 'Не удалось загрузить адрес' }}</p><button v-if="place.isError.value" type="button" class="text-link" @click="place.refetch()">Обновить адрес</button></div></div>
          <div class="pickup-payment">
            <template v-if="order.data.value.discount_amount > 0">
              <div class="pickup-payment__line small muted"><span>Без скидки</span><span class="money">{{ formatMoney(order.data.value.subtotal_amount) }}</span></div>
              <div class="pickup-payment__line small"><span>Скидка по промокоду</span><span class="money">−{{ formatMoney(order.data.value.discount_amount) }}</span></div>
            </template>
            <span class="muted">{{ ['COMPLETED', 'CANCELLED'].includes(order.data.value.status) ? 'Стоимость заказа' : 'К оплате на кассе' }}</span>
            <strong class="money">{{ formatMoney(order.data.value.total_amount) }}</strong>
          </div>
          <p class="small muted">Самовывоз. {{ order.data.value.status === 'CANCELLED' ? 'Заказ отменён.' : order.data.value.total_amount === 0 ? 'Без оплаты.' : 'Оплата при получении.' }}</p>
          <template v-if="order.data.value.status === 'COMPLETED'">
            <div v-if="needsCartCheck && !currentReorderFeedback?.linkToCart" class="notice notice--warning reorder-notice small" role="status">
              <p>Уточните результат предыдущего добавления. <RouterLink to="/cart" class="text-link">Проверить корзину</RouterLink></p>
            </div>
            <OrderReorderAction
              primary
              label="Повторить заказ"
              :order-id="order.data.value.order_id"
              :busy="addingOrderId === order.data.value.order_id"
              :disabled="reorderDisabled"
              :feedback="currentReorderFeedback"
              @add="repeatOrder"
            />
          </template>
          <RouterLink v-else-if="order.data.value.status === 'CANCELLED'" to="/" class="button button--primary button--full">Выбрать еду</RouterLink>
        </aside>
      </div>
    </template>
  </main>
</template>

<style scoped>
.page-heading h1 { overflow-wrap: anywhere; }
.pickup-ready { display: flex; align-items: center; gap: 8px; color: var(--color-success); }
.reorder-notice { margin: 0; }
.pickup-payment__line { display: flex; justify-content: space-between; gap: 8px; }
.order-layout { display: grid; grid-template-columns: minmax(0,1fr) 320px; gap: 24px; align-items: start; }.order-main { display: grid; gap: 24px; }.order-status { padding: 32px; display: grid; justify-items: start; gap: 16px; }.order-status__icon { display: grid; place-items: center; width: 64px; height: 64px; border-radius: 20px; color: #245bcc; background: #eaf1ff; }.order-status--cancelled .order-status__icon { background: #feecea; color: #b42318; }.order-status h2 { font-size: 28px; }.order-steps { padding: 0; margin: 8px 0 0; list-style: none; display: flex; width: 100%; }.order-steps li { flex: 1; display: grid; gap: 8px; position: relative; font-size: 13px; color: #6b7078; }.order-steps li::before { content: ''; height: 2px; background: #e3e5e8; position: absolute; left: 30px; right: 0; top: 15px; }.order-steps li:last-child::before { display: none; }.order-steps li > span { width: 30px; height: 30px; position: relative; z-index: 1; display: grid; place-items: center; background: #f0f1f3; border-radius: 50%; font-weight: 600; }.order-steps .order-step--done { color: #242528; }.order-steps .order-step--done > span { background: #ffdd2d; }.order-steps .order-step--done::before { background: #ffdd2d; }.order-items { padding: 24px 32px; }.order-items h2 { margin-bottom: 8px; }.order-item { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; padding: 20px 0; }.order-item + .order-item { border-top: 1px solid var(--color-border); }.order-item h3 { margin-bottom: 6px; overflow-wrap: anywhere; }.order-pickup { padding: 28px; display: grid; gap: 16px; }.pickup-number { font-size: 44px; letter-spacing: -.04em; line-height: 1; overflow-wrap: anywhere; }.pickup-address { display: flex; gap: 12px; padding: 12px 0; }.pickup-address strong { overflow-wrap: anywhere; }.pickup-payment { padding-top: 20px; border-top: 1px solid var(--color-border); display: grid; gap: 4px; }.pickup-payment strong { font-size: 28px; }.cancellation-reason { font-weight: 600; color: var(--color-danger); }
@media(max-width: 900px) { .order-layout { grid-template-columns: 1fr; gap: 16px; }.order-pickup { grid-row: 1; }.order-status { padding: 24px; }.order-items { padding: 20px 24px; }.order-main { gap: 16px; } }@media(max-width: 390px) { .order-item { flex-wrap: wrap; }.order-status h2 { font-size: 24px; } }
</style>
