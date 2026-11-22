import { http } from 'msw'
import { setupWorker } from 'msw/browser'
import { FixtureBackend } from './model'

const key = 'shawarma-client:demo:fixture-data'
let saved
try { saved = JSON.parse(localStorage.getItem(key) || 'null') } catch { saved = undefined }
const backend = new FixtureBackend(saved || undefined)
backend.persist = state => { try { localStorage.setItem(key, JSON.stringify(state)) } catch { /* Explicit demo may work in memory. */ } }
export const worker = setupWorker(http.all('*/api/v1/*', ({ request }) => backend.handle(request)))
