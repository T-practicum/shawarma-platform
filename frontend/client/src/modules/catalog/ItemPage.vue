<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import CatalogPhoto from './CatalogPhoto.vue'
import { useRoute, useRouter } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { ArrowLeft, ShoppingBag, Check, LoaderCircle, CircleAlert, Plus, X } from '@lucide/vue'
import { api, errorMessage } from '@/shared/api/client'
import { useDraftStore } from '@/modules/catalog/draft'
import { useSessionStore } from '@/modules/auth/session'
import { routeId } from '@/shared/lib/navigation'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
import QuantityControl from '@/shared/ui/QuantityControl.vue'
import AppDialog from '@/shared/ui/AppDialog.vue'
import { useSelectionActions } from '@/shared/ui/useSelectionActions'
import { updateAvailable, reloadError, requestSafeReload } from '@/app/update'
const route = useRoute()
const router = useRouter()
const desktop = ref(false)
const routeSurface = ref<HTMLElement>()
let media: MediaQueryList | undefined
function resize() { desktop.value = media?.matches ?? false }
onMounted(() => { media = window.matchMedia('(min-width: 1024px)'); resize(); media.addEventListener('change', resize) })
onBeforeUnmount(() => { media?.removeEventListener('change', resize); if (routeSurface.value instanceof HTMLDialogElement) routeSurface.value.close() })
watch(desktop, async (value) => { await nextTick(); if (value && routeSurface.value instanceof HTMLDialogElement && !routeSurface.value.open) routeSurface.value.showModal() })
const placeId = computed(() => routeId(route.params.placeId))
const itemId = computed(() => routeId(route.params.itemId))
const validIds = computed(() => placeId.value !== null && itemId.value !== null)
const menuPath = computed(() => ({ path: placeId.value !== null ? `/places/${placeId.value}` : '/', query: typeof route.query.category === 'string' ? { category: route.query.category } : {} }))
const draft = useDraftStore()
const session = useSessionStore()
const menuQuery = useQuery({ queryKey: computed(() => ['menu', placeId.value]), queryFn: ({ signal }) => api.getMenu(placeId.value!, signal), enabled: validIds, staleTime: 0 })
const placeQuery = useQuery({ queryKey: computed(() => ['place', placeId.value]), queryFn: ({ signal }) => api.getPlace(placeId.value!, signal), enabled: validIds, staleTime: 20_000 })
const item = computed(() => menuQuery.data.value?.find(value => value.id === itemId.value))
const selected = ref<number[]>([])
const quantity = ref(1)
let initializedFor = ''
watch([placeId, itemId], () => {
  if (!validIds.value) return
  const key = `${placeId.value}:${itemId.value}`
  if (key === initializedFor) return
  initializedFor = key
  selected.value = draft.placeId === placeId.value && draft.itemId === itemId.value ? [...draft.modifierIds] : []
  quantity.value = draft.placeId === placeId.value && draft.itemId === itemId.value ? draft.quantity : 1
}, { immediate: true })
watch([selected, quantity], () => { if (validIds.value) draft.setDraft({ placeId: placeId.value!, itemId: itemId.value!, modifierIds: [...selected.value], quantity: quantity.value }) }, { deep: true })
const addons = computed(() => item.value?.modifiers?.filter(value => value.type === 'ADDON') ?? [])
const exclusions = computed(() => item.value?.modifiers?.filter(value => value.type === 'EXCLUSION') ?? [])
const invalidOptions = computed(() => selected.value.some(id => !item.value?.modifiers?.some(modifier => modifier.id === id && modifier.is_available)))
const totalCents = computed(() => {
  const base = Math.round((item.value?.base_price ?? 0) * 100)
  const additions = (item.value?.modifiers ?? []).filter(modifier => selected.value.includes(modifier.id)).reduce((sum,modifier) => sum + Math.round(modifier.price * 100),0)
  return (base + additions) * quantity.value
})
const totalValid = computed(() => Number.isSafeInteger(totalCents.value) && totalCents.value > 0 && totalCents.value <= 9_999_999_999)
const money = (value: number) => new Intl.NumberFormat('ru-RU', { style: 'currency', currency: 'RUB', minimumFractionDigits: Number.isInteger(value) ? 0 : 2, maximumFractionDigits: 2 }).format(value)
const { commands, blocked, dialogOpen, saving, error, addedItemId, oldPlaceName, requestAdd, replaceCart } = useSelectionActions()
const disabled = computed(() => !item.value?.is_available || invalidOptions.value || !totalValid.value || saving.value || commands.busy || blocked.value)
const buttonLabel = computed(() => saving.value ? 'Добавляем…' : `${addedItemId.value === itemId.value ? 'Добавить ещё' : 'Добавить'} · ${money(totalCents.value / 100)}`)
function add() { if (item.value && placeId.value !== null) void requestAdd(placeId.value,item.value,selected.value,quantity.value) }
watch([item, menuQuery.isFetching, placeQuery.isFetching, () => session.isAuthenticated], () => {
  if (!session.isAuthenticated || menuQuery.isFetching.value || placeQuery.isFetching.value || !item.value) return
  const resume = draft.takeAdd(item.value, session.generation)
  if (resume && !disabled.value && menuQuery.isSuccess.value && placeQuery.isSuccess.value && placeQuery.data.value?.status === 'OPEN') add()
}, { immediate: true })
async function refresh() { await Promise.all([placeQuery.refetch(), menuQuery.refetch()]) }
function leaveItem() { void router.push(menuPath.value) }
function backdrop(event: MouseEvent) {
  if (!desktop.value || event.target !== routeSurface.value || !routeSurface.value) return
  const rect = routeSurface.value.getBoundingClientRect()
  if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) leaveItem()
}
</script>

<template>
  <component :is="desktop ? 'dialog' : 'main'" id="main-content" ref="routeSurface" class="page page--with-action item-page" :class="{ 'item-route-dialog': desktop }" :aria-label="desktop ? item?.name ?? 'Настройка блюда' : undefined" @cancel.prevent="leaveItem" @click="backdrop">
    <div class="item-page__navigation"><RouterLink :to="menuPath" class="back-link"><ArrowLeft :size="18" aria-hidden="true" />{{ placeQuery.data.value?.name ?? 'Вернуться в меню' }}</RouterLink><button v-if="desktop" class="icon-button" type="button" aria-label="Закрыть блюдо" @click="leaveItem"><X :size="22" aria-hidden="true" /></button></div>
    <div v-if="desktop && updateAvailable" class="notice notice--warning" role="alert"><div class="notice__copy"><p>{{ reloadError ?? 'Приложение обновилось. Обновите страницу, чтобы продолжить.' }}</p><button type="button" class="button button--secondary" @click="requestSafeReload">Обновить страницу</button></div></div>
    <StatePanel v-if="!validIds" title="Блюдо не найдено" message="Проверьте ссылку или выберите блюдо в меню."><RouterLink to="/" class="button button--secondary">Выбрать точку</RouterLink></StatePanel>
    <StatePanel v-else-if="menuQuery.isPending.value" title="Загружаем блюдо" kind="loading" />
    <StatePanel v-else-if="menuQuery.isError.value && !menuQuery.data.value" title="Не удалось загрузить блюдо" :message="errorMessage(menuQuery.error.value)" kind="error" action-label="Попробовать ещё раз" @action="refresh" />
    <StatePanel v-else-if="!item" title="Блюдо больше не доступно в меню" message="Состав меню изменился. Вернитесь и выберите другое блюдо."><RouterLink :to="`/places/${placeId}`" class="button button--secondary">Открыть меню</RouterLink></StatePanel>
    <template v-else>
      <div v-if="menuQuery.isError.value || placeQuery.isError.value" class="stale-notice" role="status"><span>Данные не обновились. Состав и цены проверим при добавлении.</span><button class="text-link" @click="refresh">Обновить</button></div>
      <div v-if="error" class="notice notice--error" role="alert"><CircleAlert :size="20" aria-hidden="true" /><p>{{ error }} <RouterLink v-if="commands.unknown" to="/cart" class="text-link">Проверить корзину</RouterLink></p></div>
      <div v-if="blocked" class="notice notice--warning" role="status"><p>Сначала уточните результат предыдущего действия. <RouterLink to="/cart" class="text-link">Проверить корзину</RouterLink></p></div>
      <div v-if="addedItemId === itemId" class="notice notice--success" role="status"><Check :size="20" aria-hidden="true" /><div class="notice__copy"><p>Блюдо добавлено в корзину</p><RouterLink to="/cart" class="text-link">Проверить заказ</RouterLink></div></div>
      <div class="item-layout">
        <section class="surface item-overview">
          <div class="catalog-frame item-overview__art"><CatalogPhoto :photo="item.photo" :category="item.category" eager /></div>
          <div class="item-overview__copy">
            <span class="eyebrow">{{ placeQuery.data.value?.name }}</span>
            <h1>{{ item.name }}</h1>
            <p v-if="item.description" class="muted">{{ item.description }}</p>
            <span class="money item-overview__price">{{ money(item.base_price) }}</span>
            <p v-if="!item.is_available" class="notice notice--warning">Блюдо закончилось. Выберите другое в меню.</p>
            <StatusBadge v-if="placeQuery.data.value" :status="placeQuery.data.value.status" />
          </div>
        </section>
        <section class="surface item-options" aria-label="Настройка блюда">
          <fieldset v-if="addons.length" class="option-group"><legend>Добавить</legend><p class="option-group__hint">Можно выбрать несколько добавок</p><label v-for="modifier in addons" :key="modifier.id" class="option-row" :class="{ 'option-row--disabled': !modifier.is_available }"><input v-model="selected" type="checkbox" :value="modifier.id" :disabled="(!modifier.is_available && !selected.includes(modifier.id)) || saving || commands.busy" /><span class="option-row__copy"><span>{{ modifier.name }}</span><span v-if="!modifier.is_available" class="small">Закончилось{{ selected.includes(modifier.id) ? ' — уберите из выбора' : '' }}</span></span><span class="option-row__price money">+{{ money(modifier.price) }}</span></label></fieldset>
          <fieldset v-if="exclusions.length" class="option-group"><legend>Убрать</legend><p class="option-group__hint">Без доплаты</p><label v-for="modifier in exclusions" :key="modifier.id" class="option-row" :class="{ 'option-row--disabled': !modifier.is_available }"><input v-model="selected" type="checkbox" :value="modifier.id" :disabled="(!modifier.is_available && !selected.includes(modifier.id)) || saving || commands.busy" /><span class="option-row__copy"><span>{{ modifier.name }}</span><span v-if="!modifier.is_available" class="small">Сейчас недоступно</span></span><span class="option-row__price money">0 ₽</span></label></fieldset>
          <div v-if="!addons.length && !exclusions.length" class="stack"><h2>Ваше блюдо</h2><p class="muted">Дополнительных опций нет. Выберите количество.</p></div>
          <div v-if="invalidOptions" class="notice notice--warning" role="alert"><div class="notice__copy"><p>Некоторые выбранные опции изменились или недоступны. Проверьте состав.</p><button class="text-link" @click="selected = []">Сбросить выбранные опции</button></div></div>
          <div class="item-quantity"><strong>Количество</strong><QuantityControl v-model="quantity" :disabled="saving || commands.busy" :label="item.name" /></div>
          <div class="item-options__bottom"><div class="row" style="justify-content: space-between"><span class="muted">{{ quantity > 1 ? `За ${quantity} шт.` : 'За 1 шт.' }}</span><strong class="money">{{ money(totalCents / 100) }}</strong></div><p class="small muted">Стоимость проверим при добавлении. Оплата на кассе при получении.</p><p v-if="!totalValid" class="field-error" role="alert">Сумма превышает допустимый размер заказа. Уменьшите количество.</p><p v-if="commands.unknown" class="field-error">Сначала уточните результат предыдущего действия в корзине.</p><button class="button button--primary button--full" :disabled="disabled" @click="add"><LoaderCircle v-if="saving" class="spin" :size="20" aria-hidden="true" /><Plus v-else :size="20" aria-hidden="true" />{{ buttonLabel }}</button></div>
        </section>
      </div>
      <div class="action-bar action-bar--item"><div class="action-bar__inner"><button class="button button--primary" :disabled="disabled" @click="add"><LoaderCircle v-if="saving" class="spin" :size="20" aria-hidden="true" /><ShoppingBag v-else :size="20" aria-hidden="true" />{{ buttonLabel }}</button></div></div>
    </template>
    <AppDialog v-model:open="dialogOpen" title="Начать корзину в другой точке?" :busy="saving" confirm-label="Заменить корзину" cancel-label="Оставить корзину" @confirm="replaceCart"><p>Блюда из точки «{{ oldPlaceName }}» будут удалены. Добавим выбранное блюдо из точки «{{ placeQuery.data.value?.name }}».</p><p>Сначала очистим текущую корзину, затем добавим блюдо. Если добавление не получится, сообщим об этом.</p></AppDialog>
  </component>
</template>

<style scoped>
.item-page__navigation { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
.item-page__navigation .icon-button { margin-top: -12px; }
.item-route-dialog { position: fixed; max-width: 640px; width: calc(100% - 48px); max-height: calc(100dvh - 48px); margin: auto; padding: 24px; border: 0; border-radius: 24px; color: #242528; background: #f5f6f7; overflow: auto; box-shadow: 0 16px 48px rgb(36 37 40 / 16%); }
.item-route-dialog::backdrop { background: rgb(20 24 32 / 40%); }
.item-route-dialog .item-layout { display: block; }
.item-route-dialog .item-overview { grid-template-columns: minmax(0, 2fr) minmax(0, 3fr); align-items: start; padding: 20px; margin-bottom: 16px; }
.item-route-dialog .item-overview__art { aspect-ratio: 4 / 3; }
.item-route-dialog h1 { font-size: 28px; line-height: 36px; }
@media(min-width:768px) { .action-bar--item { display: none; } .item-page { padding-bottom: 48px; } }
</style>
