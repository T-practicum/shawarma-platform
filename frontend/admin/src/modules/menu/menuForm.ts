import type {
  MenuCategory,
  MenuItem,
  MenuItemUpdate,
  MenuModifier,
  ModifierType,
} from '../../shared/api/models'

export type MenuCategoryOption = {
  value: MenuCategory
  label: string
  hint: string
  image: string
}

const baseUrl = import.meta.env.BASE_URL.endsWith('/')
  ? import.meta.env.BASE_URL
  : `${import.meta.env.BASE_URL}/`

export const MENU_CATEGORIES: readonly MenuCategoryOption[] = [
  {
    value: 'SHAWARMA',
    label: 'Шаурма',
    hint: 'Основные блюда в лаваше или на тарелке',
    image: `${baseUrl}images/menu/shawarma.svg`,
  },
  {
    value: 'DRINKS',
    label: 'Напитки',
    hint: 'Морсы, лимонады, чай и кофе',
    image: `${baseUrl}images/menu/drinks.svg`,
  },
  {
    value: 'SNACKS',
    label: 'Закуски',
    hint: 'Картофель, соусы и лёгкие дополнения',
    image: `${baseUrl}images/menu/snacks.svg`,
  },
] as const

export function categoryLabel(category: MenuCategory): string {
  return MENU_CATEGORIES.find((item) => item.value === category)?.label ?? category
}

export function categoryImageUrl(category: MenuCategory | null | undefined): string {
  return (
    MENU_CATEGORIES.find((item) => item.value === category)?.image ??
    `${baseUrl}images/menu/fallback.svg`
  )
}

export function fallbackCategoryImageUrl(): string {
  return `${baseUrl}images/menu/fallback.svg`
}

export function unicodeLength(value: string): number {
  return Array.from(value).length
}

export function parsePriceInput(
  raw: string,
  options: { min: number; subject: 'dish' | 'addon' },
): { ok: true; value: number; normalized: string } | { ok: false; error: string } {
  const rangeError =
    options.subject === 'dish'
      ? 'Введите цену от 1 до 99 999 999,99 ₽ с точностью до копеек.'
      : 'Введите цену от 0 до 99 999 999,99 ₽ с точностью до копеек.'
  const compact = raw.replace(/[\s\u00a0]/g, '').replace(',', '.')
  if (!compact) return { ok: false, error: rangeError }
  const match = /^(\d+)(?:\.(\d+))?$/.exec(compact)
  if (!match) return { ok: false, error: rangeError }

  const integerPart = match[1]!
  const fractionPart = match[2] ?? ''
  if (fractionPart.length > 2 && /[1-9]/.test(fractionPart.slice(2))) {
    return { ok: false, error: rangeError }
  }
  const centsFraction = (fractionPart + '00').slice(0, 2)
  const numeric = Number(`${integerPart}.${centsFraction}`)
  if (!Number.isFinite(numeric) || numeric < options.min || numeric > 99999999.99) {
    return { ok: false, error: rangeError }
  }
  const normalized = Number.isInteger(numeric)
    ? String(numeric)
    : numeric.toFixed(2).replace('.', ',')
  return { ok: true, value: numeric, normalized }
}

export function formatPriceForInput(value: number): string {
  return Number.isInteger(value) ? String(value) : value.toFixed(2).replace('.', ',')
}

export function parseCookingTimeInput(
  raw: string,
): { ok: true; value: number } | { ok: false; error: string } {
  const trimmed = raw.trim()
  if (!/^\d+$/.test(trimmed)) {
    return { ok: false, error: 'Введите целое количество минут от 1.' }
  }
  const value = Number(trimmed)
  if (!Number.isSafeInteger(value) || value < 1 || value > 2147483647) {
    return { ok: false, error: 'Время приготовления должно быть от 1 минуты.' }
  }
  return { ok: true, value }
}

export type MenuItemDraft = {
  name: string
  description: string
  base_price: number
  category: MenuCategory
  cooking_time: number
}

export function normalizeDescription(value: string): string | null {
  return value.trim().length > 0 ? value : null
}

export function buildMenuItemPatch(baseline: MenuItem, draft: MenuItemDraft): MenuItemUpdate {
  const baseDescription = baseline.description ?? null
  const nextDescription = normalizeDescription(draft.description)
  return {
    ...(draft.name !== baseline.name ? { name: draft.name } : {}),
    ...(nextDescription !== baseDescription ? { description: nextDescription } : {}),
    ...(draft.base_price !== baseline.base_price ? { base_price: draft.base_price } : {}),
    ...(draft.category !== baseline.category ? { category: draft.category } : {}),
    ...(draft.cooking_time !== baseline.cooking_time ? { cooking_time: draft.cooking_time } : {}),
  }
}

export function conflictingMenuItemFields(
  baseline: MenuItem,
  current: MenuItem,
  changes: MenuItemUpdate,
): string[] {
  const labels: Record<keyof MenuItemUpdate, string> = {
    name: 'название',
    description: 'описание',
    base_price: 'цену',
    category: 'категорию',
    cooking_time: 'время приготовления',
    is_archived: 'архивный статус',
  }
  const fields: (keyof MenuItemUpdate)[] = [
    'name',
    'description',
    'base_price',
    'category',
    'cooking_time',
    'is_archived',
  ]
  return fields
    .filter((field) => changes[field] !== undefined)
    .filter((field) => (baseline[field] ?? null) !== (current[field] ?? null))
    .map((field) => labels[field])
}

export function matchesMenuItemDesired(
  item: MenuItem,
  desired: {
    name?: string | undefined
    description?: string | null | undefined
    base_price?: number | undefined
    category?: MenuCategory | undefined
    cooking_time?: number | undefined
    is_archived?: boolean | undefined
  },
): boolean {
  return (
    (desired.name === undefined || item.name === desired.name) &&
    (desired.description === undefined || (item.description ?? null) === desired.description) &&
    (desired.base_price === undefined || item.base_price === desired.base_price) &&
    (desired.category === undefined || item.category === desired.category) &&
    (desired.cooking_time === undefined || item.cooking_time === desired.cooking_time) &&
    (desired.is_archived === undefined || item.is_archived === desired.is_archived)
  )
}

export function matchesMenuModifierDesired(
  modifier: MenuModifier,
  desired: {
    name?: string | undefined
    type?: ModifierType | undefined
    price?: number | undefined
  },
): boolean {
  return (
    (desired.name === undefined || modifier.name === desired.name) &&
    (desired.type === undefined || modifier.type === desired.type) &&
    (desired.price === undefined || modifier.price === desired.price)
  )
}
