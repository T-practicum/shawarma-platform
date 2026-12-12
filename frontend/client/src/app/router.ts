import { createRouter, createWebHistory } from 'vue-router'
import { useSessionStore } from '@/modules/auth/session'
import { provider } from '@/modules/miniapp/launch'
import { exchange, launchError, ticket } from '@/modules/miniapp/gateway'
import { useDraftStore } from '@/modules/catalog/draft'
import { updateAvailable } from './update'
import PlacesPage from '@/modules/catalog/PlacesPage.vue'
import MenuPage from '@/modules/catalog/MenuPage.vue'

import { safeReturnPath } from '@/shared/lib/navigation'

const scrollPositions = new Map<string, { left: number; top: number }>()
export const router = createRouter({
  history: createWebHistory(),
  routes: [
    // Public entry screens share the first bundle to avoid a request waterfall on direct visits.
    { path: '/', component: PlacesPage, meta: { title: 'Выберите точку' } },
    { path: '/favorites', component: PlacesPage, props: { favoritesOnly: true }, meta: { title: 'Избранные точки', private: true } },
    { path: '/places/:placeId(\\d+)', component: MenuPage, meta: { title: 'Меню' } },
    { path: '/places/:placeId(\\d+)/reviews', name: 'place-reviews', component: () => import('@/modules/catalog/PlaceReviewsPage.vue'), meta: { title: 'Отзывы о точке', private: true } },
    { path: '/places/:placeId(\\d+)/items/:itemId(\\d+)', component: () => import('@/modules/catalog/ItemPage.vue'), meta: { title: 'Блюдо' } },
    { path: '/login', component: () => import('@/modules/auth/AuthPage.vue'), meta: { title: 'Вход' } },
    { path: '/connect', component: () => import('@/modules/miniapp/ConnectPage.vue'), meta: { title: 'Привязка мессенджера' } },
    { path: '/register', component: () => import('@/modules/auth/AuthPage.vue'), meta: { title: 'Регистрация' } },
    { path: '/cart', component: () => import('@/modules/cart/CartPage.vue'), meta: { title: 'Корзина', private: true } },
    { path: '/orders', component: () => import('@/modules/orders/OrdersPage.vue'), meta: { title: 'Ваши заказы', private: true } },
    { path: '/orders/:orderId(\\d+)', component: () => import('@/modules/orders/OrderPage.vue'), meta: { title: 'Заказ', private: true } },
    { path: '/:pathMatch(.*)*', component: () => import('./NotFoundPage.vue'), meta: { title: 'Страница не найдена' } },
  ],
  scrollBehavior(to, from, saved) {
    if (saved) return saved
    // The review anchor is mounted after the order has loaded.
    if (to.hash === '#review' && to.params.orderId) return false
    if (to.hash) return { el: to.hash, top: 96 }
    if (to.path === '/' && from.path === '/' && (to.query.view === 'map') !== (from.query.view === 'map')) {
      return to.query.view === 'map' ? { top: 0 } : scrollPositions.get('/') ?? { top: 0 }
    }
    if (to.path === from.path) return false
    if (/^\/places\/\d+$/.test(to.path) && scrollPositions.has(to.path)) return scrollPositions.get(to.path)!
    return { top: 0 }
  },
})

router.beforeEach(async (to, from) => {
  if (from.path && !(from.path === '/' && from.query.view === 'map')) {
    scrollPositions.set(from.path, { left: window.scrollX, top: window.scrollY })
  }
  const session = useSessionStore()
  if (!session.initialized) await session.restore()
  if (provider && !session.isAuthenticated && !ticket.value && !launchError.value && (to.meta.private || to.path === '/login')) {
    await exchange()
  }
  if (to.meta.private && !session.isAuthenticated) return { path: '/login', query: { returnTo: to.fullPath } }
  if ((to.path === '/login' || to.path === '/register') && session.isAuthenticated) return safeReturnPath(to.query.returnTo)
})
router.afterEach((to) => {
  if (provider) {
    history.replaceState({ ...history.state, miniapp: provider }, '')
    if (to.path !== '/login' && (!to.params.itemId || !useSessionStore().isAuthenticated)) useDraftStore().cancelAdd()
  }
  const title = to.path === '/' && to.query.view === 'map' ? 'Карта точек' : to.meta.title || 'Shawarma'
  document.title = `${String(title)} — Shawarma`
})
router.onError((error) => {
  if (/dynamically imported module|Importing a module|Loading chunk|module script/i.test(error.message)) updateAvailable.value = true
})
