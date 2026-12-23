import { z } from 'zod'
import type { components as BusinessComponents, operations as BusinessOperations } from './generated/business'
import type { components as ClientComponents } from './generated/client'

export type KitchenOrder = BusinessComponents['schemas']['KitchenOrder']
export type Place = ClientComponents['schemas']['Place']
export type TokenResponse = BusinessComponents['schemas']['TokenResponse']
export type Employee = BusinessComponents['schemas']['EmployeeDTO']
export type EmployeeCreate = BusinessComponents['schemas']['EmployeeCreateRequest']
export type EmployeeUpdate = BusinessComponents['schemas']['EmployeeUpdateRequest']
export type AdminPlaceCreate = BusinessComponents['schemas']['PlaceCreateRequest']
export type AdminManagerCreate = BusinessComponents['schemas']['ManagerCreateRequest']
export type ManagedPlace = BusinessComponents['schemas']['ManagedPlaceResponse']
export type PlaceCoordinates = BusinessComponents['schemas']['PlaceCoordinates']
export type PlaceCoordinatesUpdate = BusinessComponents['schemas']['PlaceCoordinatesUpdateRequest']
export type PlaceScheduleUpdate = BusinessComponents['schemas']['PlaceScheduleUpdateRequest']
export type PlaceStatusResponse = BusinessComponents['schemas']['PlaceStatusResponse']
export type PlacePause = BusinessComponents['schemas']['PlacePauseRequest']
export type MenuItem = BusinessComponents['schemas']['MenuItem']
export type MenuModifier = BusinessComponents['schemas']['MenuModifier']
export type StopListItem = BusinessComponents['schemas']['StopListItem']
export type StopListUpdate = BusinessComponents['schemas']['StopListUpdateRequest']
export type StopListResponse = BusinessComponents['schemas']['StopListResponse']
export type MenuCategory = MenuItem['category']
export type ModifierType = MenuModifier['type']
export type MenuItemCreate = BusinessComponents['schemas']['MenuItemCreateRequest']
export type MenuItemUpdate = BusinessComponents['schemas']['MenuItemUpdateRequest']
export type MenuModifierCreate = BusinessComponents['schemas']['MenuModifierCreateRequest']
export type MenuModifierUpdate = BusinessComponents['schemas']['MenuModifierUpdateRequest']
export type Photo = BusinessComponents['schemas']['Photo']
export type UploadedPhoto = BusinessComponents['schemas']['UploadedPhoto']
export type PlacePromoCode = BusinessComponents['schemas']['PlacePromoCodeResponse']
export type PlacePromoCodesPage = BusinessComponents['schemas']['PlacePromoCodesResponse']
export type PromoDiscountType = PlacePromoCode['discount_type']
export type PromoCodeCreate =
  BusinessOperations['createPlacePromoCode']['requestBody']['content']['application/json']
export type PromoCodeCreated =
  BusinessOperations['createPlacePromoCode']['responses'][201]['content']['application/json']
export type OrderStatus = KitchenOrder['status']
export type CancellationReason = NonNullable<KitchenOrder['cancellation_reason']>
export type OrderStatusCommand =
  | {
      status: 'COOKING' | 'READY' | 'COMPLETED'
      cancellation_reason?: never
      cancellation_comment?: never
    }
  | {
      status: 'CANCELLED'
      cancellation_reason: CancellationReason
      cancellation_comment?: string | null
    }

export const safeIdSchema = z.number().int().positive().max(Number.MAX_SAFE_INTEGER)
const dateTimeSchema = z.string().datetime({ offset: true })
const moneySchema = z.number().finite().min(0).max(99999999.99)
const textSchema = z.string().refine((value) => value.trim().length > 0)
export const cancellationReasonSchema = z.enum([
  'OUT_OF_STOCK',
  'KITCHEN_OVERLOADED',
  'TECHNICAL_FAILURE',
  'CLIENT_CANCELLED',
  'CLIENT_NO_SHOW',
])

// Validate the fields used by the interface before enabling commands. DTO types
// remain generated from OpenAPI; these are checks at the untrusted JSON boundary.
export const kitchenOrderSchema = z
  .object({
    order_id: safeIdSchema,
    place_id: safeIdSchema,
    created_at: dateTimeSchema,
    cooking_started_at: dateTimeSchema.nullable(),
    ready_at: dateTimeSchema.nullable(),
    completed_at: dateTimeSchema.nullable(),
    cancelled_at: dateTimeSchema.nullable(),
    cancellation_reason: cancellationReasonSchema.nullable(),
    cancellation_comment: z.string().nullable(),
    status: z.enum(['CREATED', 'ACCEPTED', 'COOKING', 'READY', 'COMPLETED', 'CANCELLED']),
    order_type: z.literal('PICKUP'),
    customer_name: textSchema,
    total_amount: moneySchema,
    items: z
      .array(
        z.object({
          menu_item_id: safeIdSchema.nullable().optional(),
          dish_name: textSchema,
          base_price: moneySchema.min(1),
          quantity: z.number().int().min(1).max(2147483647),
          subtotal: moneySchema,
          modifiers_snapshot: z
            .array(
              z
                .object({
                  type: z.enum(['ADDON', 'EXCLUSION']),
                  name: textSchema,
                  price: moneySchema,
                })
                .refine((modifier) => modifier.type !== 'EXCLUSION' || modifier.price === 0),
            )
            .nullable(),
        }),
      )
      .min(1),
  })
  .superRefine((order, context) => {
    const fail = (field: string) =>
      context.addIssue({
        code: z.ZodIssueCode.custom,
        path: [field],
        message: 'Missing stage data',
      })
    if (['COOKING', 'READY', 'COMPLETED'].includes(order.status) && !order.cooking_started_at)
      fail('cooking_started_at')
    if (['READY', 'COMPLETED'].includes(order.status) && !order.ready_at) fail('ready_at')
    if (order.status === 'COMPLETED' && !order.completed_at) fail('completed_at')
    if (order.status === 'CANCELLED' && (!order.cancelled_at || !order.cancellation_reason))
      fail('cancellation_reason')
  })

export const queueSchema = z.array(kitchenOrderSchema).superRefine((orders, context) => {
  const ids = new Set<number>()
  for (const order of orders) {
    if (ids.has(order.order_id) || !['ACCEPTED', 'COOKING', 'READY'].includes(order.status)) {
      context.addIssue({ code: z.ZodIssueCode.custom, message: 'Invalid active queue' })
    }
    ids.add(order.order_id)
  }
})

export const photoSchema = z
  .object({
    url: z.string().min(1),
    width: z.number().int().min(1),
    height: z.number().int().min(1),
  })
  .nullable()

export const uploadedPhotoSchema = z.object({
  photo_id: z.string().uuid(),
  content_type: z.literal('image/jpeg'),
  size_bytes: z.number().int().min(1),
  width: z.number().int().min(1).max(1600),
  height: z.number().int().min(1).max(1600),
})

export const placeCoordinatesValueSchema = z.strictObject({
  latitude: z
    .number()
    .finite('Укажите корректную широту.')
    .min(-90, 'Широта должна быть от −90 до 90.')
    .max(90, 'Широта должна быть от −90 до 90.')
    .refine(hasAtMostSixDecimals, 'Укажите широту с точностью до 6 знаков после запятой.'),
  longitude: z
    .number()
    .finite('Укажите корректную долготу.')
    .min(-180, 'Долгота должна быть от −180 до 180.')
    .max(180, 'Долгота должна быть от −180 до 180.')
    .refine(hasAtMostSixDecimals, 'Укажите долготу с точностью до 6 знаков после запятой.'),
})

export const placeCoordinatesSchema = placeCoordinatesValueSchema.nullable()

export const placeCoordinatesUpdateSchema = z.strictObject({
  coordinates: placeCoordinatesSchema,
  expected_coordinates: placeCoordinatesSchema,
})

export const placeSchema = z.object({
  id: safeIdSchema,
  photo: photoSchema,
  coordinates: placeCoordinatesSchema,
  name: textSchema,
  address: textSchema,
  status: z.enum(['OPEN', 'PAUSED', 'CLOSING_SOON', 'CLOSED']),
  paused_until: dateTimeSchema.nullable().optional(),
  opening_time: z.string().regex(/^([01]\d|2[0-3]):[0-5]\d(?::[0-5]\d)?$/),
  closing_time: z.string().regex(/^([01]\d|2[0-3]):[0-5]\d(?::[0-5]\d)?$/),
})

export const tokenResponseSchema = z.object({
  access_token: z.string().min(1),
  token_type: z.literal('Bearer'),
  expires_in: z.number().int().min(1).max(2147483647),
})

/** API lengths count Unicode code points; preserve the original text exactly. */
export function isWellFormedUnicode(value: string) {
  return Array.from(value).every((character) => {
    const code = character.codePointAt(0)!
    return code < 0xd800 || code > 0xdfff
  })
}

function unicodeText(maximum: number, databaseText = true) {
  return z.string().superRefine((value, context) => {
    const characters = Array.from(value)
    if (!characters.length || characters.length > maximum)
      context.addIssue({ code: 'custom', message: `Введите от 1 до ${maximum} символов.` })
    if (!isWellFormedUnicode(value) || (databaseText && value.includes('\u0000')))
      context.addIssue({ code: 'custom', message: 'Текст содержит недопустимый символ.' })
  })
}

export const employeeUsernameSchema = unicodeText(50)
export const employeeNameSchema = unicodeText(100)
export const employeePasswordSchema = unicodeText(64, false)
export const employeeRoleSchema = z.enum(['COOK', 'MANAGER'])
export const employeeSchema = z.object({
  id: safeIdSchema,
  place_id: safeIdSchema,
  username: employeeUsernameSchema,
  full_name: employeeNameSchema,
  role: employeeRoleSchema,
  is_active: z.boolean(),
  created_at: dateTimeSchema,
})
export const employeesSchema = z
  .array(employeeSchema)
  .refine(
    (employees) => new Set(employees.map((employee) => employee.id)).size === employees.length,
    'Список содержит повторяющиеся идентификаторы.',
  )
export const employeeCreateSchema = z.strictObject({
  username: employeeUsernameSchema,
  password: employeePasswordSchema,
  full_name: employeeNameSchema,
  role: employeeRoleSchema,
})
export const employeeUpdateSchema = z
  .strictObject({
    full_name: employeeNameSchema.optional(),
    role: employeeRoleSchema.optional(),
    is_active: z.boolean().optional(),
    password: employeePasswordSchema.optional(),
  })
  .refine((body) => Object.values(body).some((value) => value !== undefined), {
    message: 'Измените хотя бы одно поле.',
  })

export const placeTimeSchema = z
  .string()
  .regex(/^([01]\d|2[0-3]):[0-5]\d$/, 'Введите время в формате ЧЧ:ММ.')
export const placeScheduleUpdateSchema = z
  .strictObject({
    opening_time: placeTimeSchema.optional(),
    closing_time: placeTimeSchema.optional(),
  })
  .refine((body) => Object.values(body).some((value) => value !== undefined), {
    message: 'Измените время открытия или закрытия.',
  })
  .refine(
    (body) => !body.opening_time || !body.closing_time || body.opening_time < body.closing_time,
    {
      path: ['closing_time'],
      message: 'Закрытие должно быть позже открытия в тот же день.',
    },
  )
export const placeStatusResponseSchema = z.object({
  place_id: safeIdSchema,
  status: z.enum(['OPEN', 'PAUSED', 'CLOSING_SOON', 'CLOSED']),
  paused_until: dateTimeSchema.nullable(),
})
export const managedPlaceSchema = placeStatusResponseSchema
  .extend({
    photo: photoSchema,
    coordinates: placeCoordinatesSchema,
    name: unicodeText(150),
    opening_time: placeTimeSchema,
    closing_time: placeTimeSchema,
  })
  .refine((place) => place.opening_time < place.closing_time)
export const placePauseSchema = z.strictObject({
  pause_minutes: z.number().int().min(1).max(2147483647).nullable().optional(),
})

function hasAtMostTwoDecimals(value: number) {
  return Math.abs(value * 100 - Math.round(value * 100)) < 1e-8
}

function hasAtMostSixDecimals(value: number) {
  return Math.abs(value * 1_000_000 - Math.round(value * 1_000_000)) < 1e-6
}

function unicodeNonBlankText(maximum: number) {
  return unicodeText(maximum).refine((value) => value.trim().length > 0, {
    message: 'Название не может состоять только из пробелов.',
  })
}

const optionalMenuDescriptionSchema = z
  .string()
  .refine(
    (value) => isWellFormedUnicode(value) && !value.includes('\u0000'),
    'Описание содержит недопустимый символ.',
  )
  .nullable()
  .optional()

export const menuCategorySchema = z.enum(['SHAWARMA', 'DRINKS', 'SNACKS'])
export const modifierTypeSchema = z.enum(['ADDON', 'EXCLUSION'])
export const menuItemNameSchema = unicodeNonBlankText(150)
export const menuModifierNameSchema = unicodeNonBlankText(100)
export const menuItemPriceSchema = z
  .number()
  .finite('Укажите корректную цену.')
  .min(1, 'Введите цену от 1 до 99 999 999,99 ₽ с точностью до копеек.')
  .max(99999999.99, 'Введите цену от 1 до 99 999 999,99 ₽ с точностью до копеек.')
  .refine(hasAtMostTwoDecimals, 'Введите цену с точностью до копеек.')
export const menuModifierPriceSchema = z
  .number()
  .finite('Укажите корректную цену.')
  .min(0, 'Введите цену от 0 до 99 999 999,99 ₽ с точностью до копеек.')
  .max(99999999.99, 'Введите цену от 0 до 99 999 999,99 ₽ с точностью до копеек.')
  .refine(hasAtMostTwoDecimals, 'Введите цену с точностью до копеек.')
export const menuCookingTimeSchema = z
  .number()
  .int('Введите целое количество минут.')
  .min(1, 'Время приготовления должно быть не меньше 1 минуты.')
  .max(2147483647, 'Слишком большое время приготовления.')

export const menuModifierSchema = z
  .object({
    id: safeIdSchema,
    name: menuModifierNameSchema,
    price: menuModifierPriceSchema,
    type: modifierTypeSchema,
    is_available: z.boolean(),
  })
  .refine((modifier) => modifier.type !== 'EXCLUSION' || modifier.price === 0, {
    message: 'Цена исключения должна быть 0 ₽.',
  })

export const menuItemSchema = z.object({
  id: safeIdSchema,
  place_id: safeIdSchema,
  photo: photoSchema,
  name: menuItemNameSchema,
  description: optionalMenuDescriptionSchema,
  base_price: menuItemPriceSchema,
  category: menuCategorySchema,
  is_available: z.boolean(),
  is_archived: z.boolean(),
  cooking_time: menuCookingTimeSchema,
  modifiers: z.array(menuModifierSchema),
})

export const menuItemsSchema = z
  .array(menuItemSchema)
  .refine(
    (items) => new Set(items.map((item) => item.id)).size === items.length,
    'Меню содержит повторяющиеся идентификаторы блюд.',
  )

export const stopListSchema = menuItemsSchema.refine((items) => {
  if (items.some((item) => item.is_archived)) return false
  const modifierIds = items.flatMap((item) => item.modifiers.map((modifier) => modifier.id))
  return new Set(modifierIds).size === modifierIds.length
})

// Dishes and modifiers have separate ID sequences.
export function stopListItemKey({ type, id }: Pick<StopListItem, 'type' | 'id'>) {
  return `${type}:${id}`
}

export const stopListItemSchema = z.strictObject({
  id: safeIdSchema,
  type: z.enum(['MENU_ITEM', 'MODIFIER']),
  is_available: z.boolean(),
})

const stopListChangesSchema = z
  .array(stopListItemSchema)
  .min(1, 'Выберите хотя бы одну позицию.')
  .refine(
    (items) => new Set(items.map(stopListItemKey)).size === items.length,
    'В запросе одна и та же позиция указана несколько раз.',
  )

export const stopListUpdateSchema = z.strictObject({ items: stopListChangesSchema })

export const stopListResponseSchema = z.object({
  place_id: safeIdSchema,
  updated_at: dateTimeSchema,
  items: stopListChangesSchema,
})

export const menuItemCreateSchema = z.strictObject({
  name: menuItemNameSchema,
  description: optionalMenuDescriptionSchema,
  base_price: menuItemPriceSchema,
  category: menuCategorySchema,
  cooking_time: menuCookingTimeSchema,
})

export const menuItemUpdateSchema = z
  .strictObject({
    name: menuItemNameSchema.optional(),
    description: optionalMenuDescriptionSchema,
    base_price: menuItemPriceSchema.optional(),
    category: menuCategorySchema.optional(),
    cooking_time: menuCookingTimeSchema.optional(),
    is_archived: z.boolean().optional(),
  })
  .refine((body) => Object.values(body).some((value) => value !== undefined), {
    message: 'Измените хотя бы одно поле.',
  })

export const menuModifierCreateSchema = z
  .strictObject({
    name: menuModifierNameSchema,
    price: menuModifierPriceSchema,
    type: modifierTypeSchema,
    is_available: z.boolean().optional(),
  })
  .refine((modifier) => modifier.type !== 'EXCLUSION' || modifier.price === 0, {
    path: ['price'],
    message: 'Цена исключения должна быть 0 ₽.',
  })

export const menuModifierUpdateSchema = z
  .strictObject({
    name: menuModifierNameSchema.optional(),
    price: menuModifierPriceSchema.optional(),
    type: modifierTypeSchema.optional(),
  })
  .refine((body) => Object.values(body).some((value) => value !== undefined), {
    message: 'Измените хотя бы одно поле.',
  })
  .refine((modifier) => modifier.type !== 'EXCLUSION' || modifier.price === undefined || modifier.price === 0, {
    path: ['price'],
    message: 'Цена исключения должна быть 0 ₽.',
  })

export function normalizePromoCode(value: string): string {
  return value.trim().toUpperCase()
}

export const promoCodeFormatSchema = z
  .string()
  .regex(
    /^[A-Za-z0-9_-]{3,32}$/,
    'Промокод: от 3 до 32 латинских букв, цифр, дефисов или подчёркиваний.',
  )

export const promoCodeInputSchema = z.string().transform(normalizePromoCode).pipe(promoCodeFormatSchema)

export const promoDiscountTypeSchema = z.enum(['FIXED', 'PERCENT'])

export const promoDiscountValueSchema = z
  .number()
  .finite('Укажите размер скидки.')
  .min(0.01, 'Скидка должна быть не меньше 0,01.')
  .max(99999999.99, 'Скидка не может превышать 99 999 999,99.')
  .refine(hasAtMostTwoDecimals, 'Укажите значение с точностью до сотых.')

export const placePromoCodeSchema = z.object({
  promo_code_id: safeIdSchema,
  code: promoCodeFormatSchema,
  discount_type: promoDiscountTypeSchema,
  discount_value: promoDiscountValueSchema,
  user_id: safeIdSchema.nullable(),
  starts_at: dateTimeSchema.nullable(),
  expires_at: dateTimeSchema.nullable(),
  max_uses: safeIdSchema.nullable(),
  once_per_user: z.boolean(),
  used_count: z.number().int().min(0).max(Number.MAX_SAFE_INTEGER),
  created_at: dateTimeSchema,
  disabled_at: dateTimeSchema.nullable(),
})

export const placePromoCodesPageSchema = z
  .object({
    items: z.array(placePromoCodeSchema),
    next_cursor: z.string().min(1).nullable(),
  })
  .refine(
    (page) => new Set(page.items.map((item) => item.promo_code_id)).size === page.items.length,
    'Список промокодов содержит повторяющиеся идентификаторы.',
  )

export const promoCodeCreateSchema = z
  .strictObject({
    code: promoCodeInputSchema,
    discount_type: promoDiscountTypeSchema,
    discount_value: promoDiscountValueSchema,
    user_id: safeIdSchema.nullable().optional(),
    starts_at: dateTimeSchema.nullable().optional(),
    expires_at: dateTimeSchema.nullable().optional(),
    max_uses: safeIdSchema.nullable().optional(),
    once_per_user: z.boolean().optional(),
  })
  .superRefine((body, context) => {
    if (body.discount_type === 'PERCENT' && body.discount_value > 100) {
      context.addIssue({
        code: z.ZodIssueCode.custom,
        path: ['discount_value'],
        message: 'Процентная скидка не может превышать 100%.',
      })
    }
    if (
      body.starts_at &&
      body.expires_at &&
      Date.parse(body.starts_at) >= Date.parse(body.expires_at)
    ) {
      context.addIssue({
        code: z.ZodIssueCode.custom,
        path: ['expires_at'],
        message: 'Окончание действия должно быть позже начала.',
      })
    }
  })

export const promoCodeCreatedSchema = z.object({
  promo_code_id: safeIdSchema,
  code: promoCodeFormatSchema,
})

export const placesSchema = z
  .array(placeSchema)
  .refine(
    (places) => new Set(places.map((place) => place.id)).size === places.length,
    'Список точек содержит повторяющиеся идентификаторы.',
  )

export const adminPlaceCreateSchema = z
  .strictObject({
    name: unicodeNonBlankText(150),
    address: unicodeNonBlankText(255),
    opening_time: placeTimeSchema,
    closing_time: placeTimeSchema,
  })
  .refine((body) => body.opening_time < body.closing_time, {
    path: ['closing_time'],
    message: 'Закрытие должно быть позже открытия в тот же день.',
  })

export const adminManagerCreateSchema = z.strictObject({
  username: unicodeNonBlankText(50),
  password: employeePasswordSchema,
  full_name: unicodeNonBlankText(100),
})
