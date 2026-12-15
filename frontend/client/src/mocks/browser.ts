import { http, HttpResponse, passthrough } from 'msw'
import { setupWorker } from 'msw/browser'
import { demoPhone, FixtureBackend } from './model'
import type { Order } from '@/shared/api'

const key = 'shawarma-client:demo:fixture-data'
let saved
try { saved = JSON.parse(localStorage.getItem(key) || 'null') } catch { saved = undefined }
const backend = new FixtureBackend(saved || undefined)
const park = backend.places.find(place => place.id === 2)
if (park) park.coordinates = { latitude: 54.735162, longitude: 55.958481 }
const demoAccount = backend.state.accounts.find(account => account.phone === demoPhone)
const sampleOrder: Order = {
  order_id: 104, place_id: 1, status: 'COMPLETED', order_type: 'PICKUP', customer_name: 'Покупатель',
  subtotal_amount: 270, discount_amount: 0, total_amount: 270, created_at: '2026-11-17T12:00:00Z', completed_at: '2026-11-17T12:15:00Z',
  items: [{ dish_name: 'Шаурма классическая', quantity: 1, base_price: 270, subtotal: 270 }], review: null,
}
if (demoAccount) {
  const order = { ...sampleOrder, customer_name: demoAccount.name }
  restoreExampleOrders(demoAccount.user_id, [order, {
    ...order, order_id: 103, created_at: '2026-11-16T12:00:00Z', completed_at: '2026-11-16T12:15:00Z',
    review: { rating: 5, comment: 'Шаурма была горячей, заказ выдали быстро.', created_at: '2026-11-16T13:00:00Z' },
  }])
}
// The fixture owner sits below the IDs used for demo accounts and registrations.
restoreExampleOrders(6, [{
  ...sampleOrder, order_id: 102, created_at: '2026-11-19T12:00:00Z', completed_at: '2026-11-19T12:15:00Z',
  review: { rating: 5, comment: 'Успел забрать обед в перерыв. Шаурма ещё была горячей.', created_at: '2026-11-19T13:00:00Z' },
}, {
  ...sampleOrder, order_id: 101, created_at: '2026-11-18T12:00:00Z', completed_at: '2026-11-18T12:15:00Z',
  review: { rating: 4, comment: null, created_at: '2026-11-18T13:00:00Z' },
}])

function restoreExampleOrders(ownerId: number, examples: Order[]) {
  const orders = backend.state.orders[ownerId] ?? []
  const missingExamples = examples.filter(example => !orders.some(existing => existing.order_id === example.order_id))
  if (missingExamples.length) {
    backend.state.orders[ownerId] = [...orders, ...missingExamples]
      .sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at) || b.order_id - a.order_id)
  }
}
backend.persist = state => { try { localStorage.setItem(key, JSON.stringify(state)) } catch { /* Explicit demo may work in memory. */ } }
export const worker = setupWorker(
  http.get('*/images/demo/:file', ({ request }) => {
    const url = new URL(request.url)
    return url.origin === location.origin ? passthrough() : HttpResponse.redirect(new URL(url.pathname, location.origin))
  }),
  http.all('*/api/v1/*', ({ request }) => backend.handle(request)),
)
