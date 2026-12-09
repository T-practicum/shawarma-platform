<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { ArrowLeft, MapPin, Clock, MessageSquareText, ShoppingBag, Plus, Check, LoaderCircle, Store, Navigation } from '@lucide/vue'
import { api, errorMessage } from '@/shared/api/client'
import type { MenuItem } from '@/shared/api/schemas'
import { cartKey } from '@/shared/api/cache'
import { routeId } from '@/shared/lib/navigation'
import { formatCoordinates, placeMapUrl } from '@/shared/lib/coordinates'
import { useSessionStore } from '@/modules/auth/session'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
import AppDialog from '@/shared/ui/AppDialog.vue'
import { useSelectionActions } from '@/shared/ui/useSelectionActions'
import CatalogPhoto from './CatalogPhoto.vue'
import FavoriteButton from './FavoriteButton.vue'
import { useFavorites } from './favorites'
const route = useRoute()
const router = useRouter()
const session = useSessionStore()
const favorites = useFavorites()
const placeId = computed(() => routeId(route.params.placeId))
const placeQuery = useQuery({ queryKey: computed(() => ['place', placeId.value]), queryFn: ({ signal }) => api.getPlace(placeId.value!, signal), enabled: computed(() => placeId.value !== null), staleTime: 20_000, refetchInterval: 30_000 })
const menuQuery = useQuery({ queryKey: computed(() => ['menu', placeId.value]), queryFn: ({ signal }) => api.getMenu(placeId.value!, signal), enabled: computed(() => placeId.value !== null), staleTime: 20_000 })
const cartQuery = useQuery({ queryKey: computed(() => cartKey(session.user?.user_id, session.generation)), queryFn: ({ signal }) => api.getCart(signal), enabled: computed(() => session.isAuthenticated), staleTime: 10_000 })
const cart = computed(() => session.isAuthenticated ? cartQuery.data.value : undefined)
const categoryNames: Record<string,string> = { SHAWARMA: 'Шаурма', DRINKS: 'Напитки', SNACKS: 'Закуски' }
const category = computed(() => typeof route.query.category === 'string' && ['SHAWARMA','DRINKS','SNACKS'].includes(route.query.category) ? route.query.category : 'ALL')
const itemOrder = ref<number[]>([])
let orderedPlaceId: number | null = null
const categories = computed(() => ['SHAWARMA', 'DRINKS', 'SNACKS'].filter(value => menuQuery.data.value?.some(item => item.category === value)))
watch([placeId, () => menuQuery.data.value], ([id, items]) => {
  if (orderedPlaceId !== id) { itemOrder.value = []; orderedPlaceId = id }
  if (!items) return
  const incoming = new Set(items.map(item => item.id))
  itemOrder.value = [...itemOrder.value.filter(id => incoming.has(id)), ...items.filter(item => !itemOrder.value.includes(item.id)).map(item => item.id)]
}, { immediate: true })
const visibleItems = computed(() => {
  const items = new Map((menuQuery.data.value ?? []).map(item => [item.id,item]))
  return itemOrder.value.flatMap(id => { const item = items.get(id); return item && (category.value === 'ALL' || item.category === category.value) ? [item] : [] })
})
const unitCount = computed(() => cart.value?.items.reduce((sum,item) => sum + item.quantity,0) ?? 0)
const { commands, blocked, dialogOpen, saving, error, addedItemId, oldPlaceName, pending, requestAdd, replaceCart } = useSelectionActions()
const errorItemId = computed(() => {
  const selection = pending.value
  if (!error.value || blocked.value || !selection || selection.placeId !== placeId.value) return null
  return visibleItems.value.some(item => item.id === selection.item.id) ? selection.item.id : null
})
const money = (value: number) => new Intl.NumberFormat('ru-RU', { style: 'currency', currency: 'RUB', minimumFractionDigits: Number.isInteger(value) ? 0 : 2, maximumFractionDigits: 2 }).format(value)
const cartLabel = computed(() => cart.value?.total_amount === null ? 'Проверить корзину' : `Корзина · ${unitCount.value} шт. · ${money(cart.value?.total_amount ?? 0)}`)
async function refresh() { await Promise.all([placeQuery.refetch(), menuQuery.refetch()]) }
async function addItem(item: MenuItem, event: MouseEvent) {
  if (placeId.value === null) return
  const button = event.currentTarget as HTMLButtonElement
  const hadFocus = document.activeElement === button
  await requestAdd(placeId.value, item)
  await nextTick()
  if (errorItemId.value === item.id && hadFocus && button.isConnected && document.activeElement === document.body) {
    button.focus({ preventScroll: true })
  }
}
function selectCategory(value: string) { void router.replace({ query: { ...route.query, category: value === 'ALL' ? undefined : value } }) }
function itemPath(id: number) { return { path: `/places/${placeId.value}/items/${id}`, query: category.value === 'ALL' ? {} : { category: category.value } } }
</script>

<template>
  <main id="main-content" class="page" :class="{ 'page--with-action': unitCount > 0 }">
    <RouterLink to="/" class="back-link"><ArrowLeft :size="18" aria-hidden="true" />Все точки</RouterLink>
    <StatePanel v-if="placeId === null" title="Точка не найдена" message="Проверьте ссылку или выберите точку заново."><RouterLink to="/" class="button button--secondary">Выбрать точку</RouterLink></StatePanel>
    <StatePanel v-else-if="placeQuery.isPending.value || menuQuery.isPending.value" title="Загружаем меню" kind="loading" />
    <StatePanel v-else-if="(placeQuery.isError.value && !placeQuery.data.value) || (menuQuery.isError.value && !menuQuery.data.value)" title="Не удалось открыть меню" :message="errorMessage(placeQuery.error.value ?? menuQuery.error.value)" kind="error" action-label="Попробовать ещё раз" @action="refresh" />
    <template v-else-if="placeQuery.data.value">
      <div v-if="placeQuery.isError.value || menuQuery.isError.value" class="stale-notice" role="status"><span>Данные не обновились. Цены и наличие проверим при добавлении.</span><button class="text-link" @click="refresh">Обновить</button></div>
      <section class="surface place-intro">
        <div class="place-intro__main">
          <div class="place-intro__copy">
            <h1>{{ placeQuery.data.value.name }}</h1>
            <div class="place-intro__meta">
              <span><MapPin :size="16" aria-hidden="true" />{{ placeQuery.data.value.address }}</span>
              <span><Clock :size="16" aria-hidden="true" />{{ placeQuery.data.value.opening_time.slice(0,5) }}–{{ placeQuery.data.value.closing_time.slice(0,5) }}</span>
              <a v-if="placeMapUrl(placeQuery.data.value.coordinates)" :href="placeMapUrl(placeQuery.data.value.coordinates)!" target="_blank" rel="noopener noreferrer" class="map-link" :title="formatCoordinates(placeQuery.data.value.coordinates) ?? undefined" :aria-label="`Открыть точку «${placeQuery.data.value.name}» на карте`"><Navigation :size="16" aria-hidden="true" /><span>На карте</span></a>
            </div>
            <StatusBadge :status="placeQuery.data.value.status" />
          </div>
          <span v-if="placeQuery.data.value.photo" class="catalog-frame place-photo"><CatalogPhoto :photo="placeQuery.data.value.photo" eager><Store :size="28" aria-hidden="true" /></CatalogPhoto></span>
        </div>
        <div class="place-intro__actions row">
          <RouterLink :to="{ name: 'place-reviews', params: { placeId }, query: category === 'ALL' ? {} : { category } }" class="button button--secondary"><MessageSquareText :size="18" aria-hidden="true" />Отзывы</RouterLink>
          <RouterLink to="/" class="button button--secondary" aria-label="Сменить точку">Сменить</RouterLink>
          <FavoriteButton :name="placeQuery.data.value.name" :authenticated="session.isAuthenticated" :selected="favorites.selected(placeQuery.data.value.id)" :locked="favorites.locked.value" :saving="favorites.savingId.value === placeQuery.data.value.id" @toggle="favorites.toggle(placeQuery.data.value!)" />
        </div>
      </section>
      <div v-if="session.isAuthenticated && favorites.query.isError.value" class="stale-notice" role="status"><span>Не удалось загрузить избранное.</span><button type="button" class="text-link" @click="favorites.query.refetch()">Обновить избранное</button></div>
      <div v-if="favorites.failure.value?.placeId === placeQuery.data.value.id" class="notice notice--error" role="alert">{{ favorites.failure.value.message }}</div>
      <div v-if="placeQuery.data.value.status !== 'OPEN'" class="notice notice--warning"><Clock :size="20" aria-hidden="true" /><p>{{ placeQuery.data.value.status === 'CLOSING_SOON' ? 'Новые заказы уже не принимаются.' : placeQuery.data.value.status === 'PAUSED' ? 'Приём заказов на паузе.' : 'Сейчас точка закрыта.' }} Можно изучить меню и подготовить корзину.</p></div>
      <div class="menu-toolbar"><h2>Меню</h2><div class="category-tabs" role="group" aria-label="Категории меню"><button class="category-tab" :aria-pressed="category === 'ALL'" @click="selectCategory('ALL')">Всё меню</button><button v-for="value in categories" :key="value" class="category-tab" :aria-pressed="category === value" @click="selectCategory(value)">{{ categoryNames[value] }}</button></div></div>
      <div v-if="error && errorItemId === null" class="notice notice--error" role="alert">{{ error }}<RouterLink v-if="commands.unknown" to="/cart" class="text-link">Проверить корзину</RouterLink></div>
      <div v-if="blocked" class="notice notice--warning" role="status"><p>Сначала уточните результат предыдущего действия. <RouterLink to="/cart" class="text-link">Проверить корзину</RouterLink></p></div>
      <StatePanel v-if="!menuQuery.data.value?.length" title="Меню пока пустое" message="Точка ещё не добавила блюда. Выберите другую точку или обновите меню позже."><RouterLink to="/" class="button button--secondary">Выбрать точку</RouterLink></StatePanel>
      <div v-else class="menu-layout">
        <div class="menu-grid">
          <article v-for="(item, index) in visibleItems" :key="item.id" class="surface menu-card" :class="{ 'menu-card--unavailable': !item.is_available }">
            <RouterLink :to="itemPath(item.id)" class="catalog-frame menu-card__art" tabindex="-1" aria-hidden="true"><CatalogPhoto :photo="item.photo" :category="item.category" :eager="index === 0" /></RouterLink>
            <div class="menu-card__body">
              <h3><RouterLink :to="itemPath(item.id)" class="menu-card__title">{{ item.name }}</RouterLink></h3>
              <p v-if="item.description" class="menu-card__description">{{ item.description }}</p>
              <p v-if="!item.is_available" class="menu-card__unavailable">Закончилось</p>
            </div>
            <div class="menu-card__footer">
              <span class="money menu-card__price">{{ money(item.base_price) }}</span>
              <RouterLink v-if="item.modifiers?.length && item.is_available" :to="itemPath(item.id)" class="button button--secondary"><Plus :size="18" aria-hidden="true" />Добавить</RouterLink>
              <button v-else class="button button--secondary" :disabled="!item.is_available || saving || commands.busy || blocked" :aria-label="`Добавить ${item.name}`" @click="addItem(item, $event)">
                <LoaderCircle v-if="saving && pending?.item.id === item.id" class="spin" :size="18" aria-hidden="true" /><Check v-else-if="addedItemId === item.id" :size="18" aria-hidden="true" /><Plus v-else :size="18" aria-hidden="true" />{{ addedItemId === item.id ? 'Добавлено' : 'Добавить' }}
              </button>
              <p v-if="errorItemId === item.id" class="field-error menu-card__error" role="alert">{{ error }}</p>
            </div>
          </article>
        </div>
        <aside class="surface cart-preview" aria-label="Ваша корзина"><ShoppingBag class="cart-preview__icon" :size="28" aria-hidden="true" /><h2>Ваш заказ</h2><template v-if="unitCount > 0 && cart"><p class="small muted">{{ cart.place_id !== placeId ? 'Корзина из другой точки. Просмотр этого меню её сохраняет.' : 'Самовывоз из этой точки' }}</p><div class="cart-preview__lines"><div v-for="line in cart.items" :key="line.item_id" class="cart-preview__line"><span>{{ line.dish_name }}</span><span class="money">{{ line.quantity }} шт.</span></div></div><span class="cart-preview__total">{{ cart.total_amount === null ? 'Нужна проверка' : money(cart.total_amount) }}</span><RouterLink to="/cart" class="button button--primary">{{ cart.total_amount === null ? 'Проверить корзину' : 'В корзину' }}</RouterLink><p class="small muted">Оплата на кассе при получении</p></template><template v-else><p class="muted">Добавьте любимые блюда — здесь появится ваш заказ.</p><p class="small muted">Самовывоз и оплата на кассе</p></template></aside>
      </div>
      <div v-if="unitCount > 0" class="action-bar action-bar--menu"><div class="action-bar__inner"><RouterLink to="/cart" class="button button--primary"><ShoppingBag :size="20" aria-hidden="true" />{{ cartLabel }}</RouterLink></div></div>
    </template>
    <AppDialog v-model:open="dialogOpen" title="Начать корзину в другой точке?" :busy="saving" confirm-label="Заменить корзину" cancel-label="Оставить корзину" @confirm="replaceCart"><p>Блюда из точки «{{ oldPlaceName }}» будут удалены. Начнём корзину в точке «{{ placeQuery.data.value?.name }}».</p><p>Просмотр меню ничего не меняет. Заменим корзину только после вашего подтверждения.</p></AppDialog>
    <span class="sr-only" role="status" aria-live="polite">{{ addedItemId ? 'Блюдо добавлено в корзину' : '' }}</span>
  </main>
</template>

<style scoped>
.menu-card__error { flex-basis: 100%; overflow-wrap: anywhere; }
.place-intro__main { display: flex; flex: 1 1 auto; justify-content: space-between; align-items: flex-start; gap: 16px; min-width: 0; }
.place-intro__copy { min-width: 0; overflow-wrap: anywhere; }
.place-intro__actions { flex: none; flex-wrap: wrap; max-width: 100%; }
@media (min-width: 768px) {
  .place-intro__main { justify-content: flex-start; }
  .place-intro__main .place-photo { order: -1; }
}
</style>
