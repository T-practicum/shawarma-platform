import { z } from 'zod'
import type { components } from './generated/client'

export const idSchema = z.number().int().positive().max(Number.MAX_SAFE_INTEGER)
export const moneySchema = z.number().finite().min(0).max(99999999.99).refine((n) => Math.abs(n * 100 - Math.round(n * 100)) < 0.0001, 'Сумма должна быть указана в копейках')
export const dateSchema = z.iso.datetime({ offset: true })
const quantitySchema = z.number().int().min(1).max(2147483647)
const modifierTypeSchema = z.enum(['ADDON', 'EXCLUSION'])
export const placeStatusSchema = z.enum(['OPEN', 'PAUSED', 'CLOSING_SOON', 'CLOSED'])
export const orderStatusSchema = z.enum(['CREATED', 'ACCEPTED', 'COOKING', 'READY', 'COMPLETED', 'CANCELLED'])
const cancellationSchema = z.enum(['OUT_OF_STOCK', 'KITCHEN_OVERLOADED', 'TECHNICAL_FAILURE', 'CLIENT_CANCELLED', 'CLIENT_NO_SHOW'])
export const photoSchema = z.object({
  url: z.string().min(1),
  width: z.number().int().min(1),
  height: z.number().int().min(1),
})
function hasAtMostSixDecimals(value: number) {
  return Math.abs(value * 1_000_000 - Math.round(value * 1_000_000)) < 1e-6
}
export const placeCoordinatesValueSchema = z.strictObject({
  latitude: z.number().finite().min(-90).max(90).refine(hasAtMostSixDecimals, 'Широта должна содержать не более 6 знаков после запятой'),
  longitude: z.number().finite().min(-180).max(180).refine(hasAtMostSixDecimals, 'Долгота должна содержать не более 6 знаков после запятой'),
})
export const placeCoordinatesSchema = placeCoordinatesValueSchema.nullable()
export const promoCodeSchema = z.string()
  .trim()
  .regex(/^[A-Za-z0-9_-]{3,32}$/, 'Введите от 3 до 32 латинских букв, цифр, дефисов или подчёркиваний')
  .transform((value) => value.toUpperCase())
export const promoPreviewRequestSchema = z.object({ promo_code: promoCodeSchema })
const checkoutAmountsSchema = z.object({
  subtotal_amount: moneySchema,
  discount_amount: moneySchema,
  total_amount: moneySchema,
})
function hasMatchingTotal(amounts: z.infer<typeof checkoutAmountsSchema>) {
  return Math.round(amounts.subtotal_amount * 100) - Math.round(amounts.discount_amount * 100) === Math.round(amounts.total_amount * 100)
}
export const promoPreviewResponseSchema = checkoutAmountsSchema.refine(hasMatchingTotal, 'Некорректный расчёт скидки по промокоду')
export const REVIEW_COMMENT_LIMIT = 500
const reviewRatingSchema = z.number().int().min(1).max(5)
export const reviewCommentSchema = z.string()
  .refine((comment) => [...comment].length <= REVIEW_COMMENT_LIMIT, `Максимум ${REVIEW_COMMENT_LIMIT} символов`)
  .refine((comment) => !/[\uD800-\uDFFF]/u.test(comment) && !comment.includes('\0'), 'Комментарий содержит недопустимый символ')
export const orderReviewRequestSchema = z.object({ rating: reviewRatingSchema, comment: reviewCommentSchema.nullish() })
export const orderReviewSchema = z.object({ rating: reviewRatingSchema, comment: reviewCommentSchema.nullable(), created_at: dateSchema })
export const placeReviewsSchema = z.object({ items: z.array(orderReviewSchema), next_cursor: z.string().nullable() })
export const completedOrderSchema = z.object({
  order_id: idSchema, place_id: idSchema, total_amount: moneySchema, created_at: dateSchema,
  completed_at: dateSchema.nullable(), review: orderReviewSchema.nullable(),
})
export const completedOrdersSchema = z.object({ items: z.array(completedOrderSchema), next_cursor: z.string().nullable() })

export const placeSchema = z.object({
  id: idSchema, name: z.string().min(1), address: z.string().min(1), status: placeStatusSchema,
  opening_time: z.string().regex(/^(?:[01]\d|2[0-3]):[0-5]\d$/), closing_time: z.string().regex(/^(?:[01]\d|2[0-3]):[0-5]\d$/),
  paused_until: dateSchema.nullish(), photo: photoSchema.nullable().default(null),
  coordinates: placeCoordinatesSchema.default(null),
})
export const modifierSchema = z.object({ id: idSchema, name: z.string().min(1), price: moneySchema, type: modifierTypeSchema, is_available: z.boolean() })
  .refine((m) => m.type !== 'EXCLUSION' || m.price === 0, 'Исключение не имеет цены')
export const menuItemSchema = z.object({
  id: idSchema, name: z.string().min(1), description: z.string().nullish(), base_price: moneySchema.refine((n) => n >= 1),
  category: z.enum(['SHAWARMA', 'DRINKS', 'SNACKS']), is_available: z.boolean(), modifiers: z.array(modifierSchema).default([]),
  photo: photoSchema.nullable().default(null),
})
const selectedModifierSchema = z.object({ modifier_id: idSchema, type: modifierTypeSchema, name: z.string().min(1), price: moneySchema, is_available: z.boolean() })
  .refine((m) => m.type !== 'EXCLUSION' || m.price === 0, 'Исключение не имеет цены')
export const cartItemSchema = z.object({
  item_id: idSchema, menu_item_id: idSchema, dish_name: z.string().min(1), quantity: quantitySchema,
  selected_modifiers: z.array(selectedModifierSchema).nullable(), is_available: z.boolean(), subtotal: moneySchema.nullable(),
}).refine((i) => i.is_available ? i.subtotal !== null && (i.selected_modifiers ?? []).every((modifier) => modifier.is_available) : i.subtotal === null, 'Некорректная доступность позиции')
export const cartSchema = z.object({
  cart_id: idSchema.nullable(), place_id: idSchema.nullable(), items: z.array(cartItemSchema), total_amount: moneySchema.nullable(), updated_at: dateSchema.nullable(),
}).superRefine((cart, ctx) => {
  const empty = cart.items.length === 0
  if (empty && (cart.cart_id !== null || cart.place_id !== null || cart.updated_at !== null || cart.total_amount !== 0))
    ctx.addIssue({ code: 'custom', message: 'Некорректная пустая корзина' })
  if (!empty && (cart.cart_id === null || cart.place_id === null || cart.updated_at === null))
    ctx.addIssue({ code: 'custom', message: 'У корзины нет точки или идентификатора' })
  const unavailable = cart.items.some((item) => !item.is_available)
  if (unavailable !== (cart.total_amount === null)) ctx.addIssue({ code: 'custom', message: 'Недоступный состав не имеет полного итога' })
  if (!unavailable && cart.total_amount !== null) {
    const sum = cart.items.reduce((total, item) => total + Math.round((item.subtotal ?? 0) * 100), 0)
    if (!Number.isSafeInteger(sum) || sum !== Math.round(cart.total_amount * 100)) ctx.addIssue({ code: 'custom', message: 'Итог не соответствует позициям' })
  }
})
const orderModifierSchema = z.object({ type: modifierTypeSchema, name: z.string().min(1), price: moneySchema })
  .refine((m) => m.type !== 'EXCLUSION' || m.price === 0, 'Исключение не имеет цены')
const orderItemSchema = z.object({ dish_name: z.string().min(1), base_price: moneySchema.refine((n) => n >= 1), quantity: quantitySchema, subtotal: moneySchema, modifiers_snapshot: z.array(orderModifierSchema).nullish() })
  .refine((item) => {
    const unit = BigInt(Math.round(item.base_price * 100)) + (item.modifiers_snapshot ?? []).reduce((sum, modifier) => sum + BigInt(Math.round(modifier.price * 100)), 0n)
    return unit * BigInt(item.quantity) === BigInt(Math.round(item.subtotal * 100))
  }, 'Стоимость позиции не соответствует снимку')
export const orderSchema = checkoutAmountsSchema.partial({ subtotal_amount: true, discount_amount: true }).extend({
  order_id: idSchema, place_id: idSchema, status: orderStatusSchema, order_type: z.literal('PICKUP'), customer_name: z.string().min(1),
  created_at: dateSchema, items: z.array(orderItemSchema).min(1),
  cooking_started_at: dateSchema.nullish(), ready_at: dateSchema.nullish(), completed_at: dateSchema.nullish(), cancelled_at: dateSchema.nullish(),
  cancellation_reason: cancellationSchema.nullish(), cancellation_comment: z.string().nullish(),
  // Earlier versions of the backend omit review. An explicit null enables the form.
  review: orderReviewSchema.nullish(),
}).refine(
  (order) => (order.subtotal_amount === undefined) === (order.discount_amount === undefined),
  'Нет полной информации о скидке',
).transform((order) => ({
  ...order,
  // Orders from the previous API and saved demo orders omit both fields.
  subtotal_amount: order.subtotal_amount ?? order.total_amount,
  discount_amount: order.discount_amount ?? 0,
})).superRefine((order, ctx) => {
  if (order.status === 'CANCELLED' && (!order.cancelled_at || !order.cancellation_reason)) ctx.addIssue({ code: 'custom', message: 'Нет данных об отмене заказа' })
  const sum = order.items.reduce((total, item) => total + Math.round(item.subtotal * 100), 0)
  if (!Number.isSafeInteger(sum) || sum !== Math.round(order.subtotal_amount * 100)) ctx.addIssue({ code: 'custom', message: 'Сумма позиций не соответствует итогу до скидки' })
  if (!hasMatchingTotal(order)) {
    ctx.addIssue({ code: 'custom', message: 'Итог заказа не соответствует скидке' })
  }
})
export const tokenResponseSchema = z.object({ access_token: z.string().min(1), token_type: z.literal('Bearer'), expires_in: z.number().int().min(1).max(2147483647) })
export const registerResponseSchema = z.object({ user_id: idSchema, name: z.string().min(1), phone: z.string(), created_at: dateSchema })
export const errorResponseSchema = z.object({ code: z.string().min(1), message: z.string().optional(), status: z.number().int().optional(), path: z.string().optional(), timestamp: z.string().optional() })

export type Photo = z.infer<typeof photoSchema>
export type PlaceCoordinates = z.infer<typeof placeCoordinatesSchema>
export type Place = z.infer<typeof placeSchema>
export type MenuItem = z.infer<typeof menuItemSchema>
export type Modifier = z.infer<typeof modifierSchema>
export type Cart = z.infer<typeof cartSchema>
export type CartItem = z.infer<typeof cartItemSchema>
export type Order = z.infer<typeof orderSchema>
export type OrderReview = z.infer<typeof orderReviewSchema>
export type OrderReviewRequest = z.infer<typeof orderReviewRequestSchema>
export type PlaceReviews = z.infer<typeof placeReviewsSchema>
export type CompletedOrder = z.infer<typeof completedOrderSchema>
export type CompletedOrders = z.infer<typeof completedOrdersSchema>
export type PromoPreviewRequest = z.infer<typeof promoPreviewRequestSchema>
export type PromoPreviewResponse = z.infer<typeof promoPreviewResponseSchema>
export type CreateOrderRequest = components['schemas']['CreateOrderRequest']
export type TokenResponse = z.infer<typeof tokenResponseSchema>
export type RegisterRequest = { name: string; phone: string; password: string }
export type LoginRequest = { phone: string; password: string }
export type AddCartItemRequest = { menu_item_id: number; quantity: number; selected_modifiers?: { modifier_id: number }[] }
