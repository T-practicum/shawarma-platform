import { z } from 'zod'
import { ApiError } from '../../shared/api/errors'
import { idSchema, type Cart } from '../../shared/api/schemas'
import { environment, inspectStorage, readStorage, writeStorage } from '../../shared/lib/storage'

export const markerSchema = z.object({
  environment: z.string(), userId: idSchema, attemptId: z.string().min(1), startedAt: z.iso.datetime(),
  placeId: idSchema, fingerprint: z.string(), state: z.enum(['submitting', 'unknown']), orderId: idSchema.nullable().default(null),
  body: z.object({ promo_code: z.string().optional() }).optional(),
  notify: z.enum(['TELEGRAM', 'MAX']).optional(),
})
export type CheckoutMarker = z.infer<typeof markerSchema>
const receiptSchema = markerSchema.pick({ environment: true, userId: true, attemptId: true, startedAt: true }).extend({ orderId: idSchema })
export type CheckoutReceipt = z.infer<typeof receiptSchema>
export const markerKey = (userId: number) => `shawarma-client:${environment}:${userId}:checkout`
const receiptKey = (userId: number) => `shawarma-client:${environment}:${userId}:checkout-confirmed`
const memoryReceipts = new Map<number, CheckoutReceipt>()
export function readReceipt(userId: number): CheckoutReceipt | null {
  const raw = readStorage('local', receiptKey(userId))
  if (raw) {
    try {
      const receipt = receiptSchema.parse(JSON.parse(raw))
      if (receipt.userId === userId && receipt.environment === environment) return receipt
    } catch { /* A receipt is optional context; malformed data must not infer an outcome. */ }
  }
  return memoryReceipts.get(userId) ?? null
}
/** Preserve a proven ID even when its account is no longer the visible session. */
export function saveReceipt(marker: CheckoutMarker, orderId: number): void {
  const receipt = receiptSchema.parse({ ...marker, orderId })
  const previous = readReceipt(marker.userId)
  if (previous && Date.parse(previous.startedAt) > Date.parse(receipt.startedAt)) return
  memoryReceipts.set(marker.userId, receipt)
  writeStorage('local', receiptKey(marker.userId), JSON.stringify(receipt))
}
export function readMarker(userId: number): CheckoutMarker | null {
  const inspected = inspectStorage('local', markerKey(userId))
  if (!inspected.accessible) throw new ApiError('Не удалось проверить состояние оформления. Проверьте доступные заказы и попробуйте обновить страницу', { kind: 'local' })
  const raw = inspected.value
  if (!raw) return null
  try {
    const marker = markerSchema.parse(JSON.parse(raw))
    if (marker.userId !== userId || marker.environment !== environment) throw new Error('Marker identity differs')
    return marker
  } catch { throw new ApiError('Не удалось восстановить состояние оформления. Откройте ваши заказы', { kind: 'local' }) }
}
export function inspectPendingAttempt(userId: number): { pending: boolean; error: string | null } {
  try { return { pending: readMarker(userId) !== null, error: null } } catch (error) { return { pending: true, error: error instanceof Error ? error.message : 'Не удалось проверить состояние оформления' } }
}
export function hasPendingAttempt(userId: number): boolean { return inspectPendingAttempt(userId).pending }
export function saveMarker(marker: CheckoutMarker): void {
  if (!writeStorage('local', markerKey(marker.userId), JSON.stringify(marker))) throw new ApiError('Не удалось сохранить состояние оформления. Попробуйте ещё раз', { kind: 'local' })
}
export function sameAttempt(a: CheckoutMarker, b: CheckoutMarker): boolean { return a.environment === b.environment && a.userId === b.userId && a.attemptId === b.attemptId }
export function updateMarker(marker: CheckoutMarker): boolean {
  const current = readMarker(marker.userId)
  if (!current || !sameAttempt(current, marker)) return false
  saveMarker(marker)
  return true
}
export function closeMarker(marker: CheckoutMarker): boolean {
  const current = readMarker(marker.userId)
  if (!current || !sameAttempt(current, marker)) return false
  return writeStorage('local', markerKey(marker.userId), null)
}
/** A canonical snapshot, independent of JSON field order or updated_at. */
export function cartFingerprint(cart: Cart): string {
  return JSON.stringify({ place: cart.place_id, total: cart.total_amount, items: cart.items.map((item) => ({
    id: item.item_id, dish: item.menu_item_id, quantity: item.quantity, available: item.is_available, subtotal: item.subtotal,
    modifiers: (item.selected_modifiers ?? []).map((modifier) => ({ id: modifier.modifier_id, type: modifier.type, price: modifier.price, available: modifier.is_available })).sort((a, b) => a.id - b.id),
  })).sort((a, b) => a.id - b.id) })
}
