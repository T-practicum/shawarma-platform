import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { VueQueryPlugin } from '@tanstack/vue-query'
import '@fontsource/inter/latin-400.css'
import '@fontsource/inter/cyrillic-400.css'
import '@fontsource/inter/latin-600.css'
import '@fontsource/inter/cyrillic-600.css'
import '@fontsource/inter/latin-700.css'
import '@fontsource/inter/cyrillic-700.css'
import './app/theme.css'
import App from './app/App.vue'
import { router } from './app/router'
import { queryClient } from './shared/api/cache'
import { useSessionStore } from './modules/auth/session'
import { updateAvailable } from './app/update'
import { initializeHost } from './modules/miniapp/launch'
import { setLaunch } from './modules/miniapp/gateway'

async function bootstrap() {
  if (import.meta.env.MODE === 'demo') {
    const { worker } = await import('./mocks/browser')
    await worker.start({ onUnhandledRequest: 'bypass', quiet: true })
  }
  const app = createApp(App)
  const pinia = createPinia()
  app.use(pinia)
  const launch = await initializeHost()
  if (launch) {
    setLaunch(launch.initData, launch.payload)
    router.options.history.replace(launch.path)
  }
  await useSessionStore(pinia).restore()
  app.use(VueQueryPlugin, { queryClient })
  app.use(router)
  try { await router.isReady() } catch (error) { if (!updateAvailable.value) throw error }
  app.mount('#app')
}

void bootstrap().catch(() => {
  const root = document.getElementById('app')
  if (root) {
    root.innerHTML = '<main style="max-width:440px;margin:64px auto;padding:24px;font-family:system-ui"><h1>Не удалось открыть приложение</h1><p>Обновите страницу, чтобы попробовать ещё раз.</p><button type="button" style="padding:16px;border:0;border-radius:12px;background:#ffdd2d">Обновить страницу</button></main>'
    root.querySelector('button')?.addEventListener('click', () => location.reload())
  }
})
