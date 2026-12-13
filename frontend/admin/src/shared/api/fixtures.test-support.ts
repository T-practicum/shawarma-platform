import type { Employee, KitchenOrder, TokenResponse } from './models'

export function employeeFixture(overrides: Partial<Employee> = {}): Employee {
  return {
    id: 1,
    place_id: 1,
    username: 'cook',
    full_name: 'Иван Иванов',
    role: 'COOK',
    is_active: true,
    created_at: '2026-11-11T10:00:00Z',
    ...overrides,
  }
}

export function tokenFixture(claims: Record<string, unknown> = {}): TokenResponse {
  const now = Math.floor(Date.now() / 1000)
  const payload = {
    employee_id: 1,
    place_id: 1,
    role: 'COOK',
    full_name: 'Иван Иванов',
    sub: 'cook',
    iat: now,
    exp: now + 900,
    jti: 'test-jti',
    ...claims,
  }
  const encode = (data: object) =>
    btoa(String.fromCharCode(...new TextEncoder().encode(JSON.stringify(data))))
      .replace(/=/g, '')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
  return {
    access_token: `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode(payload)}.test-signature`,
    token_type: 'Bearer',
    expires_in: 900,
  }
}

export function orderFixture(overrides: Partial<KitchenOrder> = {}): KitchenOrder {
  return {
    order_id: 105,
    place_id: 1,
    created_at: '2026-11-11T10:00:00Z',
    cooking_started_at: null,
    ready_at: null,
    completed_at: null,
    cancelled_at: null,
    cancellation_reason: null,
    cancellation_comment: null,
    status: 'ACCEPTED',
    order_type: 'PICKUP',
    customer_name: 'Анна',
    total_amount: 300,
    items: [
      {
        menu_item_id: null,
        dish_name: 'Шаурма классическая',
        base_price: 300,
        quantity: 1,
        subtotal: 300,
        modifiers_snapshot: null,
      },
    ],
    ...overrides,
  } as KitchenOrder
}
