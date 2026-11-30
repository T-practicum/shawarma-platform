import type { AddCartItemRequest, MenuItem, Order } from '@/shared/api/schemas'

export function getReorderItems(order: Order, menu: MenuItem[]): AddCartItemRequest[] {
  const items: AddCartItemRequest[] = []
  for (const item of order.items) {
    // Order snapshots only contain names. A name must identify exactly one dish in this menu.
    const dishes = menu.filter(dish => dish.name === item.dish_name)
    const dish = dishes[0]
    if (dishes.length !== 1 || !dish?.is_available) continue

    const snapshot = item.modifiers_snapshot ?? []
    const modifierIds = new Set<number>()
    for (const option of snapshot) {
      const matches = dish.modifiers.filter(modifier => modifier.name === option.name && modifier.type === option.type)
      const modifier = matches[0]
      if (matches.length !== 1 || !modifier?.is_available) break
      modifierIds.add(modifier.id)
    }
    if (modifierIds.size !== snapshot.length) continue

    items.push({ menu_item_id: dish.id, quantity: item.quantity, selected_modifiers: Array.from(modifierIds, modifier_id => ({ modifier_id })) })
  }
  return items
}
