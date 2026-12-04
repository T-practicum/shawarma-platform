import { createApp, watch } from 'vue'
import { createPinia } from 'pinia'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import PrimeVue from 'primevue/config'
import '@fontsource/inter/400.css'
import '@fontsource/inter/500.css'
import '@fontsource/inter/600.css'
import '@fontsource/inter/700.css'
import App from './app/App.vue'
import { createAppRouter } from './app/router'
import { isDemoMode, useSessionStore } from './modules/auth/session'
import './app/theme.css'

async function bootstrap() {
  if (isDemoMode) {
    const { startMocking } = await import('./mocks/browser')
    await startMocking()
  }
  const app = createApp(App)
  const pinia = createPinia()
  app.use(pinia)
  const session = useSessionStore(pinia)
  await session.restore()
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
        refetchOnWindowFocus: true,
        refetchOnReconnect: true,
        staleTime: 3_000,
      },
      mutations: { retry: false, networkMode: 'always' },
    },
  })
  const router = createAppRouter(session)
  watch(
    () => session.generation,
    () => {
      void queryClient.cancelQueries()
      queryClient.clear()
      if (!session.isAuthenticated && !router.currentRoute.value.meta.public) {
        void router.replace({
          path: '/login',
          query: { redirect: router.currentRoute.value.fullPath },
        })
      }
    },
    { flush: 'sync' },
  )
  app.use(VueQueryPlugin, { queryClient })
  watch(
    () => session.accessGeneration,
    () => {
      const staleManagement = {
        predicate: (query: { queryKey: readonly unknown[] }) =>
          query.queryKey[2] === 'management' && query.queryKey[3] !== session.accessGeneration,
      }
      void queryClient.cancelQueries(staleManagement)
      queryClient.removeQueries(staleManagement)
      if (!session.canManage && router.currentRoute.value.meta.manager)
        void router.replace('/kitchen')
    },
    { flush: 'sync' },
  )
  app.use(PrimeVue, { unstyled: true })
  app.use(router)
  await router.isReady()
  app.mount('#app')
}

void bootstrap().catch(() => {
  const root = document.getElementById('app')
  if (root)
    root.textContent =
      'Не удалось запустить приложение. Обновите страницу. Если ошибка повторится, обратитесь к администратору.'
})
