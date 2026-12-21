import { ref } from 'vue'
import { defineStore } from 'pinia'
import { z } from 'zod'
import { idSchema, type MenuItem } from '../../shared/api/schemas'
import { environment, readStorage, writeStorage } from '../../shared/lib/storage'
const schema = z.object({ placeId: idSchema, itemId: idSchema, modifierIds: z.array(idSchema), quantity: z.number().int().min(1).max(2147483647) })
type Draft = z.infer<typeof schema>
const key = `shawarma-client:${environment}:draft`
const promoKey = `shawarma-client:${environment}:promo-draft`
const promoDraftSchema = z.object({ userId: idSchema, cartId: idSchema, code: z.string().min(1) })

export function readPromoDraft(userId: number, cartId: number): string {
  const saved = readStorage('session', promoKey)
  if (!saved) return ''
  try {
    const parsed = promoDraftSchema.parse(JSON.parse(saved))
    return parsed.userId === userId && parsed.cartId === cartId ? parsed.code : ''
  } catch {
    return ''
  }
}

export function savePromoDraft(userId: number, cartId: number, code: string): void {
  if (!code.trim()) {
    writeStorage('session', promoKey, null)
    return
  }
  writeStorage('session', promoKey, JSON.stringify({ userId, cartId, code }))
}

export function clearPromoDraft(): void {
  writeStorage('session', promoKey, null)
}
export const useDraftStore = defineStore('dish-draft', () => {
  const placeId = ref<number | null>(null), itemId = ref<number | null>(null), modifierIds = ref<number[]>([]), quantity = ref(1)
  let pendingAdd: { selection: string; generation: number } | undefined
  function selection(item: MenuItem) {
    const modifiers = modifierIds.value.map(id => item.modifiers?.find(option => option.id === id))
    return JSON.stringify([placeId.value, item.id, item.base_price, quantity.value, modifiers])
  }
  function deferAdd(item: MenuItem, generation: number) {
    pendingAdd = { selection: selection(item), generation }
  }
  function takeAdd(item: MenuItem, generation: number) {
    const intent = pendingAdd
    pendingAdd = undefined
    return intent && intent.generation + 1 === generation && intent.selection === selection(item)
  }
  function cancelAdd() { pendingAdd = undefined }
  function persist(): boolean {
    if (placeId.value === null || itemId.value === null) return writeStorage('session', key, null)
    return writeStorage('session', key, JSON.stringify({ placeId: placeId.value, itemId: itemId.value, modifierIds: modifierIds.value, quantity: quantity.value }))
  }
  function setDraft(value: Draft) {
    const draft = schema.parse(value)
    placeId.value = draft.placeId; itemId.value = draft.itemId; modifierIds.value = [...new Set(draft.modifierIds)]; quantity.value = draft.quantity
    return persist()
  }
  function clear() { cancelAdd(); placeId.value = null; itemId.value = null; modifierIds.value = []; quantity.value = 1; persist() }
  if (typeof window !== 'undefined') {
    window.addEventListener('customer-account-switched', () => {
      clear()
      clearPromoDraft()
    })
  }
  const saved = readStorage('session', key)
  if (saved) { try { setDraft(schema.parse(JSON.parse(saved))) } catch { clear() } }
  return { placeId, itemId, modifierIds, quantity, setDraft, clear, persist, deferAdd, takeAdd, cancelAdd }
})
