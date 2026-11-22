import { ref } from 'vue'
import { defineStore } from 'pinia'
import { z } from 'zod'
import { idSchema } from '../../shared/api/schemas'
import { environment, readStorage, writeStorage } from '../../shared/lib/storage'
const schema = z.object({ placeId: idSchema, itemId: idSchema, modifierIds: z.array(idSchema), quantity: z.number().int().min(1).max(2147483647) })
type Draft = z.infer<typeof schema>
const key = `shawarma-client:${environment}:draft`
export const useDraftStore = defineStore('dish-draft', () => {
  const placeId = ref<number | null>(null), itemId = ref<number | null>(null), modifierIds = ref<number[]>([]), quantity = ref(1)
  function persist(): boolean {
    if (placeId.value === null || itemId.value === null) return writeStorage('session', key, null)
    return writeStorage('session', key, JSON.stringify({ placeId: placeId.value, itemId: itemId.value, modifierIds: modifierIds.value, quantity: quantity.value }))
  }
  function setDraft(value: Draft) {
    const draft = schema.parse(value)
    placeId.value = draft.placeId; itemId.value = draft.itemId; modifierIds.value = [...new Set(draft.modifierIds)]; quantity.value = draft.quantity
    return persist()
  }
  function clear() { placeId.value = null; itemId.value = null; modifierIds.value = []; quantity.value = 1; persist() }
  const saved = readStorage('session', key)
  if (saved) { try { setDraft(schema.parse(JSON.parse(saved))) } catch { clear() } }
  return { placeId, itemId, modifierIds, quantity, setDraft, clear, persist }
})
