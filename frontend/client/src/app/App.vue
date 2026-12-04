<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { ShoppingBag, ReceiptText, UtensilsCrossed, LogOut, UserRound, WifiOff } from '@lucide/vue'
import { api } from '@/shared/api'
import { cartKey } from '@/shared/api/cache'
import { useSessionStore } from '@/modules/auth/session'
import { clearPromoDraft, useDraftStore } from '@/modules/catalog/draft'
import { useCheckoutStore } from '@/modules/checkout/store'
import { updateAvailable, reloadError, requestSafeReload } from './update'

const route = useRoute()
const router = useRouter()
const session = useSessionStore()
const draft = useDraftStore()
const checkout = useCheckoutStore()
const online = ref(navigator.onLine)
const demo = import.meta.env.MODE === 'demo'
let manualLogout = false
const cart = useQuery({
  queryKey: computed(() => cartKey(session.user?.user_id, session.generation)),
  queryFn: ({ signal }) => api.getCart(signal),
  enabled: computed(() => session.isAuthenticated),
  staleTime: 15_000,
})
const count = computed(() => cart.data.value?.items.reduce((sum, item) => sum + item.quantity, 0) ?? 0)
function updateOnline() { online.value = navigator.onLine }
async function logout() {
  manualLogout = true
  draft.clear()
  clearPromoDraft()
  const pendingSignOut = session.signOut()
  try {
    await router.push('/')
    await pendingSignOut
  } finally {
    manualLogout = false
  }
}
onMounted(() => { window.addEventListener('online', updateOnline); window.addEventListener('offline', updateOnline) })
onBeforeUnmount(() => { window.removeEventListener('online', updateOnline); window.removeEventListener('offline', updateOnline) })
watch(() => session.isAuthenticated, (authenticated) => {
  if (!authenticated && route.meta.private && !manualLogout) void router.replace({ path: '/login', query: { returnTo: route.fullPath } })
})
watch(() => route.path, async () => {
  await nextTick()
  const heading = document.querySelector<HTMLElement>('main h1, main')
  if (heading) { heading.tabIndex = -1; heading.focus({ preventScroll: true }) }
})
</script>

<template>
  <a href="#main-content" class="skip-link">Перейти к содержимому</a>
  <header class="site-header">
    <div class="site-header__inner">
      <RouterLink to="/" class="brand" aria-label="Shawarma, выбрать точку"><span class="brand__mark"><UtensilsCrossed :size="22" aria-hidden="true" /></span><span>Shawarma</span></RouterLink>
      <nav class="site-nav" aria-label="Основная навигация">
        <RouterLink to="/" class="nav-link nav-link--catalog">Меню</RouterLink>
        <RouterLink to="/orders" class="nav-link" :class="{ 'nav-link--active': route.path.startsWith('/orders') }"><ReceiptText :size="20" aria-hidden="true" /><span>Заказы</span></RouterLink>
        <RouterLink to="/cart" class="nav-link" aria-label="Корзина" :class="{ 'nav-link--active': route.path === '/cart' }"><ShoppingBag :size="20" aria-hidden="true" /><span class="nav-link__cart-label">Корзина</span><span v-if="count" class="cart-count">{{ count > 99 ? '99+' : count }}</span></RouterLink>
        <details v-if="session.isAuthenticated" class="account-menu"><summary class="nav-link" aria-label="Меню аккаунта"><UserRound :size="20" aria-hidden="true" /><span class="account-name">{{ session.user?.name }}</span></summary><div class="account-menu__panel surface"><span class="small muted">{{ session.user?.name }}</span><button class="button button--secondary" type="button" @click="logout"><LogOut :size="18" aria-hidden="true" />Выйти</button></div></details>
        <RouterLink v-else to="/login" class="nav-link nav-link--login"><UserRound :size="20" aria-hidden="true" /><span>Войти</span></RouterLink>
      </nav>
    </div>
  </header>
  <div v-if="demo" class="demo-banner">Демонстрационный режим · заказы сохраняются только в этом браузере</div>
  <div v-if="!online" class="connection-banner" role="status"><WifiOff :size="18" aria-hidden="true" />Нет связи. Последние данные доступны, действия требуют подключения.</div>
  <div v-if="checkout.pendingAttempt && route.path !== '/cart'" class="recovery-banner" role="status"><span>Уточняем результат оформления.</span><RouterLink to="/cart" class="text-link">Проверить заказ</RouterLink></div>
  <div v-if="updateAvailable" class="recovery-banner" role="alert"><span>{{ reloadError ?? 'Приложение обновилось. Обновите страницу, чтобы продолжить.' }}</span><button type="button" class="button button--secondary" @click="requestSafeReload">Обновить страницу</button></div>
  <RouterView />
  <footer class="site-footer"><span>Shawarma</span><span>Самовывоз · оплата на кассе</span></footer>
</template>

<style>
.skip-link { position: fixed; left: 16px; top: -100px; background: white; padding: 12px 20px; border-radius: 12px; z-index: 100; }
.skip-link:focus { top: 12px; }
.site-header { background: #fff; border-bottom: 1px solid var(--color-border); }
.site-header__inner { max-width: 1200px; min-height: 80px; padding: 12px 24px; margin: auto; display: flex; align-items: center; justify-content: space-between; gap: 24px; }
.brand { display: flex; align-items: center; gap: 12px; font-size: 20px; font-weight: 700; letter-spacing: -.04em; }
.brand__mark { width: 44px; height: 44px; display: grid; place-items: center; border-radius: 14px; background: var(--color-accent); }
.site-nav { display: flex; align-items: center; gap: 8px; }
.nav-link { display: flex; align-items: center; justify-content: center; gap: 8px; min-height: 44px; padding: 10px 12px; border-radius: 12px; font-size: 14px; font-weight: 600; }
.nav-link:hover, .nav-link--active { background: var(--color-surface-subtle); }
.nav-link--login { background: var(--color-surface-subtle); }
.cart-count { padding: 1px 6px; border-radius: 8px; background: var(--color-accent); font-size: 12px; }
.account-menu { position: relative; }.account-menu summary { cursor: pointer; list-style: none; }.account-menu summary::-webkit-details-marker { display: none; }
.account-name { max-width: 100px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.account-menu__panel { position: absolute; right: 0; top: calc(100% + 8px); z-index: 20; padding: 20px; min-width: 200px; box-shadow: 0 8px 24px rgb(36 37 40 / 12%); display: grid; gap: 12px; }
.demo-banner { padding: 8px 16px; text-align: center; font-size: 12px; color: #62666f; background: #fff4cc; }
.connection-banner, .recovery-banner { display: flex; flex-wrap: wrap; align-items: center; justify-content: center; gap: 10px; padding: 12px 20px; font-size: 14px; background: #fff4d6; color: #805700; }
.recovery-banner { background: #eaf1ff; color: #245bcc; }
.site-footer { max-width: 1152px; margin: 0 auto; padding: 24px 0 32px; display: flex; justify-content: space-between; gap: 16px; border-top: 1px solid var(--color-border); font-size: 13px; color: var(--color-text-muted); }
@media(max-width: 768px) { .site-header__inner { min-height: 68px; gap: 10px; padding: 10px 16px; }.brand { font-size: 17px; gap: 8px; }.brand__mark { width: 36px; height: 36px; border-radius: 12px; }.site-nav { gap: 0; }.nav-link { padding: 10px; }.nav-link--catalog, .nav-link__cart-label, .account-name { display: none; }.site-footer { padding: 24px 16px; flex-direction: column; gap: 4px; }.site-footer:has(~ *) { display: none; } }
@media(max-width: 390px) { .brand > span:last-child { display: none; }.nav-link { padding: 10px 8px; } }
</style>
