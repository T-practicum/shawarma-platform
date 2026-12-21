<script setup lang="ts">
import { computed, nextTick, onScopeDispose, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { ArrowLeft, MapPin, Navigation, Trash2, ShoppingBag, LoaderCircle, CircleAlert, Info, ReceiptText } from '@lucide/vue'
import { api, ApiError, errorMessage, promoCodeSchema, type Order } from '@/shared/api'
import { cartKey } from '@/shared/api/cache'
import { formatMoney } from '@/shared/lib/money'
import { formatCoordinates, placeMapUrl } from '@/shared/lib/coordinates'
import { useSessionStore } from '@/modules/auth/session'
import { clearPromoDraft, readPromoDraft, savePromoDraft } from '@/modules/catalog/draft'
import { useCartCommands } from './commands'
import { useCheckoutStore, type AppliedPromo } from '@/modules/checkout/store'
import { cartFingerprint } from '@/modules/checkout/marker'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
import QuantityControl from '@/shared/ui/QuantityControl.vue'
import AppDialog from '@/shared/ui/AppDialog.vue'
import Notifications from '../miniapp/Notifications.vue'
import { provider, type Provider } from '../miniapp/launch'

const session = useSessionStore()
const commands = useCartCommands()
const checkout = useCheckoutStore()
const notify = ref<Provider>()
const router = useRouter()
const clearDialog = ref(false)
const limitsHint = ref<'hover' | 'open' | null>(null)
const limitsTrigger = ref<HTMLButtonElement>()
const localError = ref('')
const recoveredOrders = ref<Order[]>([])
const promoInput = ref<HTMLInputElement>()
const promoCode = ref('')
const appliedPromo = ref<AppliedPromo>()
const promoError = ref('')
const promoStatus = ref('')
const promoInvalid = ref(false)
const promoPending = ref(false)
let promoRequest: AbortController | undefined
const cart = useQuery({ queryKey: computed(() => cartKey(session.user?.user_id, session.generation)), queryFn: ({ signal }) => api.getCart(signal), enabled: computed(() => session.isAuthenticated) })
const placeId = computed(() => cart.data.value?.place_id ?? undefined)
const place = useQuery({ queryKey: computed(() => ['place', placeId.value]), queryFn: ({ signal }) => api.getPlace(placeId.value!, signal), enabled: computed(() => !!placeId.value) })
const busy = computed(() => commands.busy || ['checking', 'submitting'].includes(checkout.state))
const locked = computed(() => busy.value || checkout.pendingAttempt || commands.unknown)
const canCheckout = computed(() => !locked.value && !!cart.data.value?.items.length && cart.data.value.total_amount !== null && cart.data.value.items.every(i => i.is_available) && place.data.value?.status === 'OPEN')
const canOrder = computed(() => canCheckout.value && !promoPending.value && (!promoCode.value.trim() || !!appliedPromo.value))
const total = computed(() => appliedPromo.value?.total_amount ?? cart.data.value?.total_amount)
const menuLink = computed(() => placeId.value ? `/places/${placeId.value}` : '/')
const message = computed(() => localError.value || checkout.error || commands.error)

function hoverLimits(event: PointerEvent) {
  if (event.pointerType === 'mouse' && !limitsHint.value) limitsHint.value = 'hover'
}

watch(limitsHint, (visible, _, onCleanup) => {
  if (!visible) return
  function dismiss(event: Event) {
    if (event instanceof KeyboardEvent ? event.key === 'Escape' : !limitsTrigger.value?.contains(event.target as Node)) {
      limitsHint.value = null
    }
  }
  document.addEventListener('keydown', dismiss)
  document.addEventListener('pointerdown', dismiss)
  onCleanup(() => {
    document.removeEventListener('keydown', dismiss)
    document.removeEventListener('pointerdown', dismiss)
  })
})

function resetPromoPreview() {
  promoRequest?.abort()
  promoRequest = undefined
  promoPending.value = false
  appliedPromo.value = undefined
  promoError.value = ''
  promoInvalid.value = false
  promoStatus.value = ''
}
watch(promoCode, (value) => {
  resetPromoPreview()
  const userId = session.user?.user_id
  const cartId = cart.data.value?.cart_id
  if (userId && cartId) savePromoDraft(userId, cartId, value)
}, { flush: 'sync' })
watch(() => session.generation, () => {
  promoCode.value = ''
  resetPromoPreview()
}, { flush: 'sync' })
watch(() => [session.user?.user_id, cart.data.value?.cart_id] as const, ([userId, cartId]) => {
  if (!userId || !cartId || promoCode.value) return
  const saved = readPromoDraft(userId, cartId)
  if (saved) promoCode.value = saved
}, { immediate: true })
const fingerprint = computed(() => cart.data.value && cartFingerprint(cart.data.value))
watch([fingerprint, () => checkout.state], ([current]) => {
  if (current) checkout.clearStaleCartLimit(current)
}, { immediate: true })
watch(fingerprint, () => {
  const needsPreview = appliedPromo.value || promoPending.value
  resetPromoPreview()
  if (needsPreview && cart.data.value?.items.length) promoStatus.value = 'Корзина обновилась. Примените промокод ещё раз'
  if (!cart.data.value?.items.length) {
    promoCode.value = ''
    clearPromoDraft()
  }
}, { flush: 'sync' })
onScopeDispose(() => promoRequest?.abort())

async function applyPromo() {
  if (!canCheckout.value || promoPending.value || appliedPromo.value) return
  resetPromoPreview()
  const parsed = promoCodeSchema.safeParse(promoCode.value)
  if (!parsed.success) {
    promoError.value = parsed.error.issues[0]!.message
    promoInvalid.value = true
    promoInput.value?.focus()
    return
  }
  promoCode.value = parsed.data
  const request = new AbortController()
  promoRequest = request
  promoPending.value = true
  try {
    const preview = await api.previewPromoCode({ promo_code: parsed.data }, request.signal)
    if (request.signal.aborted) return
    if (preview.subtotal_amount !== cart.data.value?.total_amount) {
      await cart.refetch()
      if (!request.signal.aborted) promoStatus.value = 'Проверьте цены в корзине и примените промокод ещё раз'
      return
    }
    appliedPromo.value = { code: parsed.data, ...preview }
    promoStatus.value = `Промокод применён. Скидка ${formatMoney(preview.discount_amount)}`
  } catch (error) {
    if (request.signal.aborted) return
    promoError.value = errorMessage(error)
    promoInvalid.value = error instanceof ApiError && error.code === 'PROMO_CODE_NOT_APPLICABLE'
  } finally {
    if (promoRequest === request) {
      promoRequest = undefined
      promoPending.value = false
    }
  }
}

function removePromo() {
  promoCode.value = ''
  promoInput.value?.focus()
}

async function update(itemId: number, quantity: number) {
  localError.value = ''
  try { await commands.update(itemId, quantity) } catch (error) { localError.value = errorMessage(error) }
}
async function remove(itemId: number) {
  localError.value = ''
  const generation = session.generation
  const ids = cart.data.value?.items.map(item => item.item_id) ?? []
  const index = ids.indexOf(itemId)
  const neighbours = [...ids.slice(index + 1), ...ids.slice(0, index).reverse()]
  try {
    await commands.remove(itemId)
    if (session.generation !== generation) return
    await nextTick()
    const controls = neighbours.map(id => document.querySelector<HTMLElement>(`[data-cart-item="${id}"] button:not(:disabled), [data-cart-item="${id}"] a[href]`))
    const target = controls.find(control => control !== null)
      ?? document.querySelector<HTMLElement>('main .state-panel h2')
      ?? document.querySelector<HTMLElement>('main h1')
    if (target) { if (/^H[1-6]$/.test(target.tagName)) target.tabIndex = -1; target.focus() }
  } catch (error) { if (session.generation === generation) localError.value = errorMessage(error) }
}
async function clear() {
  localError.value = ''
  try { await commands.clear() } catch (error) { localError.value = errorMessage(error) } finally { clearDialog.value = false }
}
async function submit() {
  if (!cart.data.value || !canOrder.value) return
  localError.value = ''
  try {
    const order = await checkout.submit(cart.data.value, appliedPromo.value, notify.value)
    if (checkout.promoNeedsReview) {
      resetPromoPreview()
      promoError.value = checkout.error ?? ''
      checkout.error = null
      await nextTick()
      promoInput.value?.focus()
    }
    if (order) clearPromoDraft()
    if (order && session.isAuthenticated) await router.push(`/orders/${order.order_id}`)
  } catch (error) { localError.value = errorMessage(error) }
}
async function retryOrder() {
  try {
    const order = await checkout.retry()
    if (order) {
      clearPromoDraft()
      await router.push(`/orders/${order.order_id}`)
    }
  } catch (error) { localError.value = errorMessage(error) }
}
async function recover() {
  localError.value = ''
  try { recoveredOrders.value = await checkout.recover(); if (commands.unknown) await commands.recover() } catch (error) { localError.value = errorMessage(error) }
}
</script>

<template>
  <main id="main-content" class="page page--with-action">
    <RouterLink :to="menuLink" class="back-link"><ArrowLeft :size="18" aria-hidden="true" />В меню</RouterLink>
    <div class="page-heading"><div class="page-heading__copy"><h1>Ваш заказ</h1></div></div>
    <section v-if="checkout.pendingAttempt" class="checkout-recovery surface" aria-live="polite">
      <span class="checkout-recovery__icon"><ReceiptText :size="28" aria-hidden="true" /></span>
      <button v-if="checkout.marker?.body" class="button button--primary" :disabled="busy || checkout.checkingOrders" @click="retryOrder">Повторить оформление</button>
      <div><h2>Проверяем, оформился ли заказ</h2><p class="muted">Результат пока не подтверждён. Проверьте доступные заказы. Изменение корзины и новое оформление будут доступны, когда исход установлен.</p></div>
      <div class="recovery-actions"><button type="button" class="button button--primary" :disabled="checkout.checkingOrders" @click="recover"><LoaderCircle v-if="checkout.checkingOrders" class="spin" :size="20" aria-hidden="true" />Проверить</button><RouterLink to="/orders" class="button button--secondary">Открыть заказы</RouterLink></div>
      <ul v-if="recoveredOrders.length" class="recovery-orders"><li v-for="order in recoveredOrders" :key="order.order_id"><RouterLink :to="`/orders/${order.order_id}`" class="text-link">Заказ №{{ order.order_id }}</RouterLink><StatusBadge :status="order.status" /></li></ul>
    </section>
    <div v-if="message" class="notice notice--error" role="alert"><CircleAlert :size="20" aria-hidden="true" /><span>{{ message }}</span></div>
    <div v-if="commands.unknown && !checkout.pendingAttempt" class="notice notice--warning" role="status"><span>Ответ на изменение корзины не пришёл. Уточним её текущее состояние.</span><button class="text-link" type="button" :disabled="busy" @click="recover">Проверить корзину</button></div>
    <StatePanel v-if="cart.isPending.value" kind="loading" title="Загружаем корзину" />
    <StatePanel v-else-if="cart.isError.value && !cart.data.value" kind="error" title="Не удалось загрузить корзину" :message="errorMessage(cart.error.value)" action-label="Попробовать ещё раз" @action="cart.refetch()" />
    <StatePanel v-else-if="!cart.data.value?.items.length && !checkout.pendingAttempt" title="Корзина пока пустая" message="Выберите точку и добавьте то, что хочется сейчас."><RouterLink to="/" class="button button--primary">Выбрать еду</RouterLink></StatePanel>
    <div v-else-if="cart.data.value?.items.length" class="cart-layout">
      <div class="cart-list">
        <section class="cart-pickup surface" aria-label="Место получения">
          <div class="cart-pickup__heading">
            <h2>Самовывоз</h2>
            <RouterLink to="/" class="text-link small">Сменить точку</RouterLink>
          </div>
          <p v-if="place.isPending.value" class="muted small" role="status">Загружаем точку…</p>
          <template v-else-if="place.data.value">
            <div class="pickup-place"><MapPin :size="20" aria-hidden="true" /><div>
              <strong>{{ place.data.value.name }}</strong>
              <p class="muted small">{{ place.data.value.address }}</p>
            </div></div>
            <div class="cart-pickup__meta">
              <StatusBadge :status="place.data.value.status" />
              <span class="small muted">{{ place.data.value.opening_time.slice(0,5) }}–{{ place.data.value.closing_time.slice(0,5) }}</span>
              <a v-if="placeMapUrl(place.data.value.coordinates)" :href="placeMapUrl(place.data.value.coordinates)!" target="_blank" rel="noopener noreferrer" class="map-link" :title="formatCoordinates(place.data.value.coordinates) ?? undefined"><Navigation :size="16" aria-hidden="true" />На карте</a>
            </div>
          </template>
          <p v-else class="unavailable-text">Не удалось проверить точку. <button type="button" class="text-link" @click="place.refetch()">Обновить</button></p>
        </section>
        <div v-if="cart.isError.value" class="notice notice--warning" role="status">Данные не обновились. Показана последняя подтверждённая корзина.<button class="text-link" type="button" @click="cart.refetch()">Обновить</button></div>
        <div class="cart-list__heading"><h2>Состав заказа</h2><button type="button" class="text-link" :disabled="locked" @click="clearDialog = true">Очистить</button></div>
        <article v-for="item in cart.data.value.items" :key="item.item_id" :data-cart-item="item.item_id" class="cart-item surface">
          <div class="cart-item__symbol"><ShoppingBag :size="24" aria-hidden="true" /></div>
          <div class="cart-item__copy"><h3>{{ item.dish_name }}</h3><p v-for="modifier in item.selected_modifiers || []" :key="modifier.modifier_id" class="small" :class="modifier.is_available ? 'muted' : 'unavailable-text'">{{ modifier.type === 'EXCLUSION' ? 'Без: ' : '+ ' }}{{ modifier.name }}<span v-if="modifier.price"> · {{ formatMoney(modifier.price) }}</span><span v-if="!modifier.is_available"> · недоступно</span></p>
            <p v-if="!item.is_available" class="unavailable-text small">Состав недоступен. Удалите позицию или выберите замену.</p>
            <RouterLink v-if="!item.is_available" :to="`/places/${placeId}/items/${item.menu_item_id}`" class="text-link small">Выбрать состав</RouterLink>
            <div class="cart-item__controls"><QuantityControl :model-value="item.quantity" :label="`Количество: ${item.dish_name}`" :disabled="locked || !item.is_available" @update:model-value="update(item.item_id, $event)" /><button type="button" class="icon-button" :aria-label="`Удалить ${item.dish_name}`" :disabled="locked" @click="remove(item.item_id)"><Trash2 :size="20" aria-hidden="true" /></button></div>
          </div>
          <strong class="cart-item__price money">{{ item.subtotal === null ? 'Недоступно' : formatMoney(item.subtotal) }}</strong>
        </article>
      </div>
      <aside class="cart-summary surface" aria-label="Итог заказа">
        <div class="cart-summary__heading">
          <h2>Итог заказа</h2>
          <div class="cart-limits" @pointerenter="hoverLimits" @pointerleave="limitsHint === 'hover' && (limitsHint = null)">
            <button
              ref="limitsTrigger" type="button" class="icon-button" aria-label="Лимиты заказа"
              aria-describedby="cart-limits" :aria-expanded="!!limitsHint"
              @focus="limitsTrigger?.matches(':focus-visible') && (limitsHint = 'open')"
              @blur="limitsHint = null" @click="limitsHint = limitsHint === 'open' ? null : 'open'"
            >
              <Info :size="20" aria-hidden="true" />
            </button>
            <p v-show="limitsHint" id="cart-limits" role="tooltip" class="cart-limits__hint small">
              В активных заказах за последние 24&nbsp;часа — до 30&nbsp;товаров. Суммы считаем до скидок.
              До первой выдачи доступен 1&nbsp;заказ до 4&nbsp;000&nbsp;₽, затем — до 2&nbsp;заказов на общую сумму до 35&nbsp;000&nbsp;₽.
            </p>
          </div>
        </div>
        <Notifications v-if="provider" v-model="notify" :disabled="busy" />
        <form class="promo-form form-field" @submit.prevent="applyPromo">
          <label for="cart-promo">Промокод</label>
          <div class="promo-form__controls">
            <input id="cart-promo" ref="promoInput" v-model="promoCode" type="text" name="promo_code" autocomplete="off" autocapitalize="characters" :spellcheck="false" :disabled="!canCheckout" :aria-invalid="promoInvalid" aria-describedby="promo-error promo-status" />
            <button type="submit" class="button button--secondary" :disabled="!canCheckout || promoPending || !!appliedPromo || !promoCode.trim()">
              {{ promoPending ? 'Проверяем…' : 'Применить' }}
            </button>
          </div>
          <div id="promo-error" class="field-error" role="alert">{{ promoError }}</div>
          <div id="promo-status" class="small muted" role="status">{{ promoStatus }}</div>
          <button v-if="promoCode" type="button" class="text-link promo-form__remove" :disabled="locked" @click="removePromo">Убрать промокод</button>
        </form>
        <div class="cart-total">
          <div v-if="appliedPromo" class="cart-total__line small muted"><span>Без скидки</span><span class="money">{{ formatMoney(appliedPromo.subtotal_amount) }}</span></div>
          <div v-if="appliedPromo" class="cart-total__line small"><span>Скидка по промокоду</span><span class="money">−{{ formatMoney(appliedPromo.discount_amount) }}</span></div>
          <div class="cart-total__line cart-total__payable"><span>Итого</span><strong class="money">{{ formatMoney(total) }}</strong></div>
        </div>
        <p class="muted small">{{ total === 0 ? 'К оплате 0 ₽. Заказ выдадут без оплаты' : 'Оплата на кассе при получении' }}</p>
        <p v-if="cart.data.value.total_amount === null" class="unavailable-text small">Полная стоимость неизвестна. Исправьте недоступные позиции.</p>
        <p v-else-if="place.data.value && place.data.value.status !== 'OPEN'" class="small muted">Сейчас точка не принимает заказы. Корзина сохранена.</p>
        <div v-if="!checkout.pendingAttempt" class="cart-checkout"><button type="button" class="button button--primary button--full" :disabled="!canOrder" @click="submit"><LoaderCircle v-if="busy" class="spin" :size="20" aria-hidden="true" />{{ checkout.state === 'checking' ? 'Проверяем…' : checkout.state === 'submitting' ? 'Оформляем…' : `Заказать · ${formatMoney(total)}` }}</button></div>
      </aside>
    </div>
    <AppDialog v-model:open="clearDialog" title="Очистить корзину?" confirm-label="Очистить" cancel-label="Оставить заказ" :busy="busy" @confirm="clear"><p class="muted">Все позиции будут удалены. После этого можно собрать новый заказ.</p></AppDialog>
  </main>
</template>

<style scoped>
.cart-pickup { display: grid; gap: 12px; padding: 20px; overflow-wrap: anywhere; }
.cart-pickup__heading, .cart-pickup__meta { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; }
.cart-pickup__heading { justify-content: space-between; }
.cart-pickup__heading a { display: inline-flex; align-items: center; min-height: 44px; }
.cart-layout { display: grid; grid-template-columns: minmax(0, 1fr) 320px; gap: 24px; align-items: start; }
.cart-list { display: grid; gap: 12px; }.cart-list__heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 4px; }
.cart-item { display: flex; align-items: flex-start; gap: 16px; padding: 24px; }.cart-item__symbol { width: 56px; height: 56px; flex-shrink: 0; border-radius: 16px; background: #f5f6f7; display: grid; place-items: center; }
.cart-item__copy { flex: 1; min-width: 0; }.cart-item__copy h3 { margin-bottom: 8px; overflow-wrap: anywhere; }.cart-item__price { margin-left: auto; }.cart-item__controls { display: flex; align-items: center; gap: 12px; margin-top: 16px; }
.unavailable-text { color: var(--color-danger); }.cart-summary { padding: 24px; display: grid; justify-items: start; gap: 16px; position: sticky; top: 24px; }.pickup-place { display: flex; gap: 12px; }.pickup-place strong { overflow-wrap: anywhere; }.cart-total { border-top: 1px solid var(--color-border); padding-top: 20px; display: grid; gap: 4px; width: 100%; }.cart-total strong { font-size: 28px; letter-spacing: -.03em; }.cart-checkout { width: 100%; }
.promo-form { width: 100%; min-width: 0; }
.promo-form__controls { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 8px; }
.promo-form__controls .button { padding-inline: 12px; }
.promo-form__remove { justify-self: start; }
.promo-form [role]:empty { position: absolute; }
.cart-summary__heading { position: relative; display: flex; align-items: center; width: 100%; }
.cart-limits { display: flex; margin-block: -6px; }
.cart-limits .icon-button { color: var(--color-text-secondary); outline-offset: -4px; }
.cart-limits__hint {
  position: absolute; z-index: 1; top: calc(100% + 6px); left: 0;
  width: min(100%, 300px); padding: 12px 16px; border-radius: var(--radius-control);
  background: var(--color-text); color: var(--color-surface); text-wrap: balance;
  box-shadow: 0 4px 16px rgb(0 0 0 / 12%);
}
.cart-total__line { display: flex; justify-content: space-between; gap: 8px; }
.cart-total__payable { align-items: baseline; flex-wrap: wrap; }
.checkout-recovery { padding: 28px; margin-bottom: 24px; display: grid; grid-template-columns: 48px 1fr; gap: 20px; }.checkout-recovery__icon { color: var(--color-link); background: #eaf1ff; height: 48px; border-radius: 14px; display: grid; place-items: center; }.checkout-recovery h2 { margin-bottom: 8px; }.recovery-actions, .recovery-orders { grid-column: 2; }.recovery-actions { display: flex; gap: 12px; flex-wrap: wrap; }.recovery-orders { list-style: none; padding: 0; margin: 0; display: grid; gap: 12px; }.recovery-orders li { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
@media(max-width: 900px) { .cart-layout { grid-template-columns: 1fr; }.cart-summary { position: static; }.cart-checkout { position: fixed; z-index: 10; bottom: 0; left: 0; right: 0; width: auto; padding: 12px 16px calc(12px + env(safe-area-inset-bottom)); background: #fff; border-top: 1px solid var(--color-border); }.cart-item__symbol { display: none; }.cart-item { padding: 20px; }.checkout-recovery { padding: 20px; grid-template-columns: 1fr; gap: 16px; }.recovery-actions,.recovery-orders { grid-column: 1; } }
@media(max-width: 390px) { .cart-item { flex-wrap: wrap; gap: 12px; }.cart-item__price { width: 100%; margin: 0; }.cart-total strong { font-size: 26px; } }
</style>
