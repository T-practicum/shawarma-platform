import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api, ApiError, errorMessage } from '@/shared/api/client'
import type { Cart, MenuItem } from '@/shared/api/schemas'
import { useSessionStore } from '@/modules/auth/session'
import { useDraftStore } from '@/modules/catalog/draft'
import { useCartCommands } from '@/modules/cart/commands'
import { useCheckoutStore } from '@/modules/checkout/store'
import { provider } from '@/modules/miniapp/launch'

export function useSelectionActions() {
  const router = useRouter()
  const route = useRoute()
  const session = useSessionStore()
  const draft = useDraftStore()
  const commands = useCartCommands()
  const checkout = useCheckoutStore()
  const blocked = computed(() => checkout.pendingAttempt || commands.unknown)
  const dialogOpen = ref(false)
  const saving = ref(false)
  const error = ref('')
  const addedItemId = ref<number | null>(null)
  const oldPlaceName = ref('текущей точки')
  const pending = ref<{ placeId: number; item: MenuItem; modifierIds: number[]; quantity: number } | null>(null)
  let operation = 0
  watch(() => session.generation, () => {
    operation += 1
    dialogOpen.value = false; saving.value = false; error.value = ''; addedItemId.value = null; pending.value = null; oldPlaceName.value = 'текущей точки'
  })

  function loginPath(placeId: number, itemId: number) {
    const category = typeof route.query.category === 'string' ? `?category=${encodeURIComponent(route.query.category)}` : ''
    return { path: '/login', query: { returnTo: `/places/${placeId}/items/${itemId}${category}` } }
  }

  async function requestAdd(placeId: number, item: MenuItem, modifierIds: number[] = [], quantity = 1) {
    error.value = ''
    addedItemId.value = null
    if (!item.is_available || saving.value || commands.busy) return
    if (blocked.value) { error.value = 'Сначала уточните результат предыдущего действия в корзине.'; return }
    draft.setDraft({ placeId, itemId: item.id, modifierIds: [...modifierIds], quantity })
    if (!session.isAuthenticated) {
      if (provider) draft.deferAdd(item, session.generation)
      await router.push(loginPath(placeId, item.id))
      return
    }
    const selection = { placeId, item, modifierIds: [...modifierIds], quantity }
    pending.value = selection
    const generation = session.generation
    const ownOperation = ++operation
    saving.value = true
    try {
      const cart = await api.getCart()
      if (session.generation !== generation) return
      if (cart.place_id !== null && cart.place_id !== placeId && cart.items.length > 0) {
        await showConflict(cart, generation)
        return
      }
      await addPending(selection, generation)
    } catch (caught) {
      if (!session.isAuthenticated) {
        await router.push(loginPath(placeId, item.id))
        return
      }
      if (session.generation !== generation) return
      if (caught instanceof ApiError && caught.code === 'CART_PLACE_CONFLICT') {
        const cart = await api.getCart().catch(() => null)
        if (cart) await showConflict(cart, generation)
        else error.value = 'Не удалось проверить текущую корзину. Обновите данные и попробуйте ещё раз.'
      } else error.value = errorMessage(caught)
    } finally { if (operation === ownOperation) saving.value = false }
  }

  async function showConflict(cart: Cart, generation: number) {
    let placeName = 'текущей точки'
    oldPlaceName.value = 'текущей точки'
    if (cart.place_id) {
      const place = await api.getPlace(cart.place_id).catch(() => null)
      if (place) placeName = place.name
    }
    if (session.generation !== generation) return
    oldPlaceName.value = placeName
    dialogOpen.value = true
  }

  async function addPending(selection: NonNullable<typeof pending.value>, generation: number) {
    if (session.generation !== generation) return
    await commands.add(selection.placeId, {
      menu_item_id: selection.item.id,
      quantity: selection.quantity,
      selected_modifiers: selection.modifierIds.map(modifier_id => ({ modifier_id })),
    })
    if (session.generation !== generation) return
    addedItemId.value = selection.item.id
    draft.clear()
    pending.value = null
  }

  async function replaceCart() {
    if (saving.value || commands.busy || !pending.value) return
    saving.value = true
    error.value = ''
    const generation = session.generation
    const ownOperation = ++operation
    const selection = pending.value
    let cleared = false
    try {
      await commands.clear()
      cleared = true
      await addPending(selection, generation)
      dialogOpen.value = false
    } catch (caught) {
      if (!session.isAuthenticated) {
        dialogOpen.value = false
        await router.push(loginPath(selection.placeId, selection.item.id))
        return
      }
      if (session.generation !== generation) return
      error.value = cleared ? `Корзина очищена. ${commands.unknown ? 'Проверяем, добавилось ли блюдо.' : `Блюдо не добавлено. ${errorMessage(caught)}`}` : errorMessage(caught)
      dialogOpen.value = false
    } finally { if (operation === ownOperation) saving.value = false }
  }

  return { commands, blocked, dialogOpen, saving, error, addedItemId, oldPlaceName, pending, requestAdd, replaceCart }
}
