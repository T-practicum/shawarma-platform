import { createRouter, createWebHistory } from 'vue-router'
import type { useSessionStore } from '../modules/auth/session'

export function safeRedirect(value: unknown): string {
  if (typeof value !== 'string') return '/kitchen'
  return /^\/(?:kitchen(?:\/orders\/[1-9]\d*)?|stop-list|place|menu(?:\/(?:new|[1-9]\d*))?|promos(?:\/new)?|employees(?:\/(?:new|[1-9]\d*))?)$/.test(
    value,
  )
    ? value
    : '/kitchen'
}

export function createAppRouter(session: ReturnType<typeof useSessionStore>) {
  const router = createRouter({
    history: createWebHistory(import.meta.env.BASE_URL),
    routes: [
      { path: '/', redirect: '/kitchen' },
      {
        path: '/login',
        component: () => import('../modules/auth/LoginPage.vue'),
        meta: { public: true },
      },
      {
        path: '/admin',
        component: () => import('../modules/admin/AdminPage.vue'),
        meta: { public: true, admin: true },
      },
      { path: '/kitchen', component: () => import('../modules/kitchen/KitchenPage.vue') },
      {
        path: '/kitchen/orders/:orderId',
        component: () => import('../modules/kitchen/OrderPage.vue'),
      },
      { path: '/stop-list', component: () => import('../modules/stop-list/StopListPage.vue') },
      { path: '/place', component: () => import('../modules/place/PlacePage.vue') },
      {
        path: '/menu',
        component: () => import('../modules/menu/MenuListPage.vue'),
        meta: { manager: true },
      },
      {
        path: '/menu/new',
        component: () => import('../modules/menu/MenuItemFormPage.vue'),
        meta: { manager: true },
      },
      {
        path: '/menu/:itemId',
        component: () => import('../modules/menu/MenuItemFormPage.vue'),
        meta: { manager: true },
      },
      {
        path: '/promos',
        component: () => import('../modules/promos/PromoListPage.vue'),
        meta: { manager: true },
      },
      {
        path: '/promos/new',
        component: () => import('../modules/promos/PromoCreatePage.vue'),
        meta: { manager: true },
      },
      {
        path: '/employees',
        component: () => import('../modules/employees/EmployeeListPage.vue'),
        meta: { manager: true },
      },
      {
        path: '/employees/new',
        component: () => import('../modules/employees/EmployeeFormPage.vue'),
        meta: { manager: true },
      },
      {
        path: '/employees/:employeeId',
        component: () => import('../modules/employees/EmployeeFormPage.vue'),
        meta: { manager: true },
      },
      { path: '/:pathMatch(.*)*', component: () => import('./NotFoundPage.vue') },
    ],
    scrollBehavior: (_to, _from, saved) => saved ?? { top: 0 },
  })
  router.beforeEach(async (to) => {
    if (!session.initialized) await session.restore()
    if (!to.meta.public && !session.isAuthenticated)
      return { path: '/login', query: { redirect: to.fullPath } }
    if (to.path === '/login' && session.isAuthenticated) return safeRedirect(to.query.redirect)
    if (to.meta.manager) {
      try {
        await session.ensureProfile()
      } catch {
        return session.isAuthenticated
          ? '/kitchen'
          : { path: '/login', query: { redirect: to.path } }
      }
      if (!session.canManage) return '/kitchen'
    }
  })
  return router
}
