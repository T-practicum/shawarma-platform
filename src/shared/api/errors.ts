export type ErrorKind = 'http' | 'invalid-response' | 'network' | 'timeout' | 'cancelled' | 'session-changed' | 'local'
export class ApiError extends Error {
  readonly status: number | null
  readonly code: string | null
  readonly kind: ErrorKind
  readonly outcomeUnknown: boolean
  readonly dispatched: boolean
  readonly operation: string | null
  constructor(message: string, options: { status?: number | null; code?: string | null; kind?: ErrorKind; outcomeUnknown?: boolean; dispatched?: boolean; operation?: string; cause?: unknown } = {}) {
    super(message, { cause: options.cause }); this.name = 'ApiError'
    this.status = options.status ?? null; this.code = options.code ?? null; this.kind = options.kind ?? 'local'; this.outcomeUnknown = options.outcomeUnknown ?? false; this.dispatched = options.dispatched ?? false
    this.operation = options.operation ?? null
  }
}
const limitMessages = new Map([
  ['ORDER_TEMPORARILY_RESTRICTED', 'Оформление временно ограничено из-за двух неявок'],
  ['ACTIVE_ORDER_LIMIT_EXCEEDED', 'Достигнут лимит активных заказов за последние 24 часа. Проверьте раздел «Ваши заказы»'],
  ['ORDER_COOLDOWN_ACTIVE', 'Между заказами должна пройти минута'],
  ['ORDER_QUANTITY_LIMIT_EXCEEDED', 'Уменьшите количество товаров в корзине'],
  ['ORDER_VALUE_LIMIT_EXCEEDED', 'Уменьшите сумму корзины до скидок'],
])

export function orderLimitMessage(operation: string, status: number, code: string | null, message?: string) {
  if (operation !== 'createOrder' || status !== 409 || !code) return
  const fallback = limitMessages.get(code)
  if (fallback) return message?.trim() || fallback
}

export function documentedRefusal(operation: string, status: number, code: string | null): boolean {
  if (operation === 'createOrder' && status === 409 && (code === 'ORDER_IDEMPOTENCY_CONFLICT' || limitMessages.has(code ?? ''))) return true
  if (status === 401 && code === 'AUTHENTICATION_FAILED') return true
  if (status === 403 && code === 'ACCESS_DENIED') return true
  if (operation === 'createOrder' || operation === 'previewPromoCode') return (status === 400 && (code === 'CART_EMPTY' || code === 'VALIDATION_ERROR')) || (status === 409 && ['PLACE_NOT_ACCEPTING_ORDERS', 'ITEM_UNAVAILABLE', 'ORDER_AMOUNT_LIMIT_EXCEEDED', 'PROMO_CODE_NOT_APPLICABLE'].includes(code ?? ''))
  if (operation === 'register') return (status === 400 && code === 'VALIDATION_ERROR') || (status === 409 && code === 'PHONE_ALREADY_REGISTERED')
  if (operation === 'login') return status === 400 && code === 'VALIDATION_ERROR'
  if (operation === 'refreshSession') return (status === 401 && code === 'AUTHENTICATION_FAILED') || (status === 403 && code === 'ACCESS_DENIED')
  if (operation === 'logoutSession') return status === 403 && code === 'ACCESS_DENIED'
  if (operation === 'addFavorite' || operation === 'removeFavorite') return (status === 400 && code === 'VALIDATION_ERROR') || (operation === 'addFavorite' && status === 404 && code === 'RESOURCE_NOT_FOUND')
  if (operation === 'submitOrderReview') return (status === 400 && code === 'VALIDATION_ERROR') || (status === 404 && code === 'RESOURCE_NOT_FOUND') || (status === 409 && (code === 'ORDER_NOT_REVIEWABLE' || code === 'ORDER_ALREADY_REVIEWED'))
  if (['addCartItem', 'updateCartItem', 'removeCartItem', 'clearCart'].includes(operation)) return (status === 400 && code === 'VALIDATION_ERROR') || (status === 404 && code === 'RESOURCE_NOT_FOUND') || (status === 409 && ['CART_PLACE_CONFLICT', 'ITEM_UNAVAILABLE', 'CART_QUANTITY_LIMIT_EXCEEDED', 'ORDER_AMOUNT_LIMIT_EXCEEDED'].includes(code ?? ''))
  return false
}
export function errorMessage(error: unknown): string {
  if (!(error instanceof ApiError)) return 'Не удалось выполнить действие. Попробуйте ещё раз'
  const known: Record<string, string> = {
    ORDER_IDEMPOTENCY_CONFLICT: 'Эта попытка уже использована. Проверьте историю заказов.',
    AUTHENTICATION_FAILED: 'Неверный телефон или пароль', ACCESS_DENIED: 'Для этого действия нужен клиентский аккаунт',
    PHONE_ALREADY_REGISTERED: 'Этот телефон уже зарегистрирован. Войдите в аккаунт', CART_EMPTY: 'Корзина пуста. Добавьте блюдо',
    CART_PLACE_CONFLICT: 'В корзине блюда другой точки', ITEM_UNAVAILABLE: 'Блюдо или выбранная опция сейчас недоступны',
    CART_QUANTITY_LIMIT_EXCEEDED: 'Превышено допустимое количество', ORDER_AMOUNT_LIMIT_EXCEEDED: 'Сумма заказа превышает допустимый лимит',
    PLACE_NOT_ACCEPTING_ORDERS: 'Точка сейчас не принимает заказы. Корзина сохранена', RESOURCE_NOT_FOUND: 'Не удалось найти данные',
    VALIDATION_ERROR: 'Проверьте введённые данные',
    ORDER_NOT_REVIEWABLE: 'Оценить можно только выданный заказ', ORDER_ALREADY_REVIEWED: 'Отзыв для этого заказа уже сохранён',
    PROMO_CODE_NOT_APPLICABLE: 'Промокод не подходит к этому заказу или больше не действует',
  }
  if (error.kind === 'local') return error.message
  if (error.operation === 'createOrder' && error.status === 409 && !error.outcomeUnknown && limitMessages.has(error.code ?? '')) return error.message
  if (error.kind === 'session-changed') return 'Сессия изменилась. Обновите данные'
  if (error.kind === 'invalid-response') return 'Не удалось прочитать ответ сервера'
  if (error.kind === 'timeout' || error.kind === 'network') return error.outcomeUnknown ? 'Ответ не пришёл. Проверим результат' : 'Нет связи с сервером. Попробуйте ещё раз'
  if (error.kind === 'cancelled') return error.outcomeUnknown ? 'Проверяем результат отправленного действия' : 'Запрос прерван'
  if (error.status === 401 && error.operation && error.operation !== 'login') return 'Войдите снова, чтобы продолжить'
  if (error.code && known[error.code]) return known[error.code] as string
  if (error.status === 401) return 'Войдите снова, чтобы продолжить'
  return 'Не удалось выполнить действие. Попробуйте ещё раз'
}
