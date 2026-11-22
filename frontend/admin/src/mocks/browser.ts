import { setupWorker } from 'msw/browser'
import { createMockApi } from './handlers'

/** Loaded dynamically by main.ts, only in the explicitly enabled demo mode. */
export async function startMocking() {
  if (!import.meta.env.DEV || import.meta.env.VITE_ENABLE_MOCKS !== 'true') return
  let storage: Storage | undefined
  try {
    storage = window.sessionStorage
  } catch {
    /* Private browsing can block storage. */
  }
  const api = createMockApi(storage ? { storage } : {})
  const worker = setupWorker(...api.handlers)
  await worker.start({
    serviceWorker: { url: `${import.meta.env.BASE_URL}mockServiceWorker.js` },
    onUnhandledRequest: 'bypass',
    quiet: true,
  })
  return { worker, api }
}
