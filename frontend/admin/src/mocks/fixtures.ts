import type { components as BusinessComponents } from '../shared/api/generated/business'
import type { components as ClientComponents } from '../shared/api/generated/client'

type KitchenOrder = BusinessComponents['schemas']['KitchenOrder']
type OrderItem = BusinessComponents['schemas']['OrderItemSnapshot']
type Modifier = BusinessComponents['schemas']['OrderModifier']
export type StoredPromoCode = BusinessComponents['schemas']['PlacePromoCodeResponse'] & {
  place_id: number | null
}

export const demoAccounts = [
  {
    username: 'cook',
    password: 'demo1234',
    employee_id: 1,
    place_id: 1,
    role: 'COOK',
    full_name: 'Александр Соколов',
  },
  {
    username: 'manager',
    password: 'demo1234',
    employee_id: 2,
    place_id: 1,
    role: 'MANAGER',
    full_name: 'Мария Волкова',
  },
  {
    username: 'cook_2',
    password: 'demo1234',
    employee_id: 3,
    place_id: 2,
    role: 'COOK',
    full_name: 'Дамир Каримов',
  },
  {
    username: 'manager_2',
    password: 'demo1234',
    employee_id: 4,
    place_id: 2,
    role: 'MANAGER',
    full_name: 'Анна Петрова',
  },
] as const

export type DemoAccount = (typeof demoAccounts)[number]

export const demoPlaces: ClientComponents['schemas']['Place'][] = [
  {
    id: 1,
    photo: null,
    coordinates: { latitude: 54.72614, longitude: 55.94726 },
    name: 'Шаурма у Вуза',
    address: 'Уфа, ул. Заки Валиди, 32',
    status: 'OPEN',
    paused_until: null,
    opening_time: '10:00',
    closing_time: '22:00',
  },
  {
    id: 2,
    photo: null,
    coordinates: null,
    name: 'Шаурма на Ленина',
    address: 'Уфа, ул. Ленина, 20',
    status: 'OPEN',
    paused_until: null,
    opening_time: '10:00',
    closing_time: '22:00',
  },
]

function item(
  id: number | null,
  name: string,
  price: number,
  quantity = 1,
  modifiers: Modifier[] | null = null,
): OrderItem {
  const cents =
    Math.round(price * 100) +
    (modifiers ?? []).reduce((sum, modifier) => sum + Math.round(modifier.price * 100), 0)
  return {
    menu_item_id: id,
    dish_name: name,
    base_price: price,
    quantity,
    subtotal: (cents * quantity) / 100,
    modifiers_snapshot: modifiers,
  }
}

function order(
  now: number,
  id: number,
  placeId: number,
  status: 'ACCEPTED' | 'COOKING' | 'READY',
  minutes: number,
  name: string,
  items: OrderItem[],
): KitchenOrder {
  const createdAt = now - minutes * 60_000
  return {
    order_id: id,
    place_id: placeId,
    status,
    order_type: 'PICKUP',
    customer_name: name,
    created_at: new Date(createdAt).toISOString(),
    cooking_started_at: status !== 'ACCEPTED' ? new Date(createdAt + 60_000).toISOString() : null,
    ready_at: status === 'READY' ? new Date(createdAt + 5 * 60_000).toISOString() : null,
    completed_at: null,
    cancelled_at: null,
    cancellation_reason: null,
    cancellation_comment: null,
    total_amount:
      items.reduce((sum, position) => sum + Math.round(position.subtotal * 100), 0) / 100,
    items,
  }
}

/** Fresh snapshots are created for each mock instance, using its own server clock. */
export function createDemoOrders(now: number): KitchenOrder[] {
  return [
    order(now, 104, 1, 'READY', 38, 'Артём', [
      item(1, 'Шаурма классическая', 270, 1),
      item(6, 'Морс клюквенный', 110),
    ]),
    order(now, 105, 1, 'COOKING', 14, 'Екатерина', [
      item(2, 'Шаурма сырная', 310, 2, [{ type: 'EXCLUSION', name: 'Без лука', price: 0 }]),
    ]),
    order(now, 106, 1, 'READY', 11, 'Дамир', [
      item(3, 'Шаурма острая', 290, 1, [{ type: 'ADDON', name: 'Халапеньо', price: 30 }]),
      item(7, 'Картофель по-деревенски', 160),
    ]),
    order(now, 107, 1, 'ACCEPTED', 7, 'Александра', [
      item(1, 'Шаурма классическая', 270, 1, [
        { type: 'EXCLUSION', name: 'Без лука', price: 0 },
        { type: 'ADDON', name: 'Сыр', price: 40 },
      ]),
      item(1, 'Шаурма классическая', 270, 1, [
        { type: 'EXCLUSION', name: 'Без чесночного соуса', price: 0 },
      ]),
    ]),
    order(now, 108, 1, 'COOKING', 6, 'Михаил', [
      item(null, 'Шаурма с запечёнными овощами, курицей и фирменным йогуртовым соусом', 349.5, 1, [
        { type: 'EXCLUSION', name: 'Без томатов', price: 0 },
      ]),
    ]),
    order(now, 109, 1, 'ACCEPTED', 4, 'Алина', [
      item(2, 'Шаурма сырная', 310, 2),
      item(6, 'Морс клюквенный', 110, 2),
    ]),
    order(now, 110, 1, 'ACCEPTED', 2, 'Тимур', [
      item(3, 'Шаурма острая', 290, 1, [{ type: 'ADDON', name: 'Двойная курица', price: 90 }]),
    ]),
    order(now, 111, 1, 'ACCEPTED', 1, 'Полина ☀️', [
      item(7, 'Картофель по-деревенски', 160),
      item(6, 'Морс клюквенный', 110),
    ]),
    order(now, 201, 2, 'COOKING', 12, 'Руслан', [item(11, 'Шаурма классическая', 270, 2)]),
    order(now, 202, 2, 'READY', 10, 'Софья', [item(12, 'Шаурма сырная', 310)]),
    order(now, 203, 2, 'ACCEPTED', 3, 'Илья', [
      item(11, 'Шаурма классическая', 270, 1, [{ type: 'EXCLUSION', name: 'Без лука', price: 0 }]),
    ]),
  ]
}

export function createDemoMenu(): BusinessComponents['schemas']['MenuItem'][] {
  return [
    {
      id: 1,
      place_id: 1,
      photo: null,
      name: 'Шаурма классическая',
      description: 'Куриное филе, свежая капуста, огурцы, томаты и чесночный соус в тонком лаваше.',
      base_price: 270,
      category: 'SHAWARMA',
      is_available: true,
      is_archived: false,
      cooking_time: 5,
      modifiers: [
        { id: 101, name: 'Сыр', price: 40, type: 'ADDON', is_available: true },
        { id: 102, name: 'Без лука', price: 0, type: 'EXCLUSION', is_available: true },
        { id: 103, name: 'Без чесночного соуса', price: 0, type: 'EXCLUSION', is_available: true },
      ],
    },
    {
      id: 2,
      place_id: 1,
      photo: null,
      name: 'Шаурма сырная',
      description: 'Куриное филе, моцарелла, чеддер и фирменный сырный соус.',
      base_price: 310,
      category: 'SHAWARMA',
      is_available: true,
      is_archived: false,
      cooking_time: 6,
      modifiers: [
        { id: 104, name: 'Без лука', price: 0, type: 'EXCLUSION', is_available: true },
      ],
    },
    {
      id: 3,
      place_id: 1,
      photo: null,
      name: 'Шаурма острая',
      description: 'Сочное мясо, перец халапеньо, томаты и острый томатный соус.',
      base_price: 290,
      category: 'SHAWARMA',
      is_available: true,
      is_archived: false,
      cooking_time: 5,
      modifiers: [
        { id: 105, name: 'Халапеньо', price: 30, type: 'ADDON', is_available: true },
        { id: 106, name: 'Двойная курица', price: 90, type: 'ADDON', is_available: true },
      ],
    },
    {
      id: 6,
      place_id: 1,
      photo: null,
      name: 'Морс клюквенный',
      description: 'Домашний ягодный морс, 0,4 л.',
      base_price: 110,
      category: 'DRINKS',
      is_available: true,
      is_archived: false,
      cooking_time: 1,
      modifiers: [],
    },
    {
      id: 7,
      place_id: 1,
      photo: null,
      name: 'Картофель по-деревенски',
      description: 'Запечённые дольки с ароматными травами.',
      base_price: 160,
      category: 'SNACKS',
      is_available: false,
      is_archived: false,
      cooking_time: 7,
      modifiers: [
        { id: 107, name: 'Сырный соус', price: 35, type: 'ADDON', is_available: true },
      ],
    },
    {
      id: 11,
      place_id: 2,
      photo: null,
      name: 'Шаурма классическая',
      description: 'Куриное филе, овощи и фирменный соус.',
      base_price: 270,
      category: 'SHAWARMA',
      is_available: true,
      is_archived: false,
      cooking_time: 5,
      modifiers: [
        { id: 201, name: 'Без лука', price: 0, type: 'EXCLUSION', is_available: true },
      ],
    },
  ]
}

export function createDemoPromoCodes(now: number): StoredPromoCode[] {
  const day = 24 * 3600_000
  const iso = (offsetMs: number) => new Date(now + offsetMs).toISOString()
  return [
    {
      promo_code_id: 1,
      place_id: 1,
      code: 'SHAWARMA10',
      discount_type: 'PERCENT',
      discount_value: 10,
      user_id: null,
      starts_at: iso(-5 * day),
      expires_at: null,
      max_uses: null,
      once_per_user: false,
      used_count: 14,
      created_at: iso(-5 * day),
      disabled_at: null,
    },
    {
      promo_code_id: 2,
      place_id: 1,
      code: 'LUNCH50',
      discount_type: 'FIXED',
      discount_value: 50,
      user_id: null,
      starts_at: iso(-3 * day),
      expires_at: iso(7 * day),
      max_uses: 50,
      once_per_user: false,
      used_count: 12,
      created_at: iso(-3 * day),
      disabled_at: null,
    },
    {
      promo_code_id: 3,
      place_id: 1,
      code: 'VIP15',
      discount_type: 'PERCENT',
      discount_value: 15,
      user_id: 42,
      starts_at: null,
      expires_at: iso(14 * day),
      max_uses: 1,
      once_per_user: false,
      used_count: 0,
      created_at: iso(-2 * day),
      disabled_at: null,
    },
    {
      promo_code_id: 4,
      place_id: 1,
      code: 'WEEKEND20',
      discount_type: 'PERCENT',
      discount_value: 20,
      user_id: null,
      starts_at: iso(2 * day),
      expires_at: iso(5 * day),
      max_uses: 100,
      once_per_user: false,
      used_count: 0,
      created_at: iso(-1 * day),
      disabled_at: null,
    },
    {
      promo_code_id: 5,
      place_id: 1,
      code: 'FIRST5',
      discount_type: 'FIXED',
      discount_value: 70,
      user_id: null,
      starts_at: null,
      expires_at: null,
      max_uses: 5,
      once_per_user: false,
      used_count: 5,
      created_at: iso(-6 * day),
      disabled_at: null,
    },
    {
      promo_code_id: 6,
      place_id: 1,
      code: 'AUTUMN100',
      discount_type: 'FIXED',
      discount_value: 100,
      user_id: null,
      starts_at: iso(-20 * day),
      expires_at: iso(-2 * day),
      max_uses: null,
      once_per_user: false,
      used_count: 8,
      created_at: iso(-20 * day),
      disabled_at: null,
    },
    {
      promo_code_id: 7,
      place_id: 1,
      code: 'OLDWINTER',
      discount_type: 'PERCENT',
      discount_value: 15,
      user_id: null,
      starts_at: null,
      expires_at: null,
      max_uses: null,
      once_per_user: false,
      used_count: 3,
      created_at: iso(-30 * day),
      disabled_at: iso(-10 * day),
    },
    {
      promo_code_id: 8,
      place_id: 2,
      code: 'LENINA10',
      discount_type: 'PERCENT',
      discount_value: 10,
      user_id: null,
      starts_at: null,
      expires_at: null,
      max_uses: null,
      once_per_user: false,
      used_count: 2,
      created_at: iso(-4 * day),
      disabled_at: null,
    },
    {
      promo_code_id: 9,
      place_id: null,
      code: 'GLOBAL10',
      discount_type: 'PERCENT',
      discount_value: 10,
      user_id: null,
      starts_at: null,
      expires_at: null,
      max_uses: null,
      once_per_user: false,
      used_count: 14,
      created_at: iso(-12 * day),
      disabled_at: null,
    },
  ]
}
