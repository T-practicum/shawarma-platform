import type { MenuItem } from '../../shared/api/models'

function searchable(text: string) {
  return text.toLocaleLowerCase('ru').replaceAll('ё', 'е')
}

export function filterStopList(
  items: readonly MenuItem[],
  search: string,
  unavailableOnly: boolean,
) {
  const query = searchable(search.trim())
  const visible: MenuItem[] = []
  let unavailableCount = 0

  for (const dish of items) {
    if (dish.is_archived) continue
    const unavailable = dish.modifiers.filter((modifier) => !modifier.is_available)
    unavailableCount += unavailable.length + (dish.is_available ? 0 : 1)

    // A stopped dish keeps all of its options. Their own availability is independent.
    const options = unavailableOnly && dish.is_available ? unavailable : dish.modifiers
    if (unavailableOnly && dish.is_available && !options.length) continue

    const matchesDish = !query || searchable(dish.name).includes(query)
    const modifiers = matchesDish
      ? options
      : options.filter((modifier) => searchable(modifier.name).includes(query))
    if (matchesDish || modifiers.length) visible.push({ ...dish, modifiers })
  }
  return { visible, unavailableCount }
}
