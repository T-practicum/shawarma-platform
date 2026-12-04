import {
  normalizePromoCode,
  promoCodeCreateSchema,
  type PlacePromoCode,
  type PromoCodeCreate,
  type PromoDiscountType,
} from '../../shared/api/models'
import { formatDateTime, formatMoney } from '../../shared/lib/format'

export type PromoLifecycleStatus = 'ACTIVE' | 'SCHEDULED' | 'EXPIRED' | 'EXHAUSTED' | 'DISABLED'

export interface PromoFormDraft {
  code: string
  discount_type: PromoDiscountType
  discount_value: string
  audienceMode: 'all' | 'user'
  user_id: string
  usageMode: 'unlimited' | 'once' | 'limited'
  max_uses: string
  starts_at: string
  expires_at: string
}

export function createEmptyPromoDraft(): PromoFormDraft {
  return {
    code: '',
    discount_type: 'PERCENT',
    discount_value: '10',
    audienceMode: 'all',
    user_id: '',
    usageMode: 'unlimited',
    max_uses: '',
    starts_at: '',
    expires_at: '',
  }
}

export function getPromoStatus(promo: PlacePromoCode, now = Date.now()): PromoLifecycleStatus {
  if (promo.disabled_at !== null) return 'DISABLED'
  if (promo.expires_at !== null && now >= Date.parse(promo.expires_at)) return 'EXPIRED'
  if (promo.max_uses !== null && promo.used_count >= promo.max_uses) return 'EXHAUSTED'
  if (promo.starts_at !== null && now < Date.parse(promo.starts_at)) return 'SCHEDULED'
  return 'ACTIVE'
}

export function promoStatusLabel(status: PromoLifecycleStatus): string {
  switch (status) {
    case 'ACTIVE':
      return 'Активен'
    case 'SCHEDULED':
      return 'Запланирован'
    case 'EXPIRED':
      return 'Истёк'
    case 'EXHAUSTED':
      return 'Исчерпан'
    case 'DISABLED':
      return 'Отключён'
  }
}

export function promoStatusBadgeClass(status: PromoLifecycleStatus): string {
  switch (status) {
    case 'ACTIVE':
      return 'success'
    case 'SCHEDULED':
      return 'info'
    case 'EXHAUSTED':
      return 'warning'
    case 'EXPIRED':
    case 'DISABLED':
      return 'neutral'
  }
}

export function formatPromoDiscount(
  promo: Pick<PlacePromoCode, 'discount_type' | 'discount_value'>,
): string {
  if (promo.discount_type === 'PERCENT') {
    const formatted = Number.isInteger(promo.discount_value)
      ? String(promo.discount_value)
      : promo.discount_value.toLocaleString('ru-RU', { maximumFractionDigits: 2 })
    return `−${formatted}%`
  }
  return `−${formatMoney(promo.discount_value)}`
}

export function formatPromoValidity(
  promo: Pick<PlacePromoCode, 'starts_at' | 'expires_at'>,
): string {
  if (!promo.starts_at && !promo.expires_at) return 'Без срока действия'
  if (promo.starts_at && !promo.expires_at) return `С ${formatDateTime(promo.starts_at)}`
  if (!promo.starts_at && promo.expires_at) return `До ${formatDateTime(promo.expires_at)}`
  return `${formatDateTime(promo.starts_at!)} — ${formatDateTime(promo.expires_at!)}`
}

export function formatPromoUsage(promo: Pick<PlacePromoCode, 'used_count' | 'max_uses'>): string {
  if (promo.max_uses === null) return `Использован ${promo.used_count} раз`
  return `${promo.used_count} из ${promo.max_uses} использований`
}

/** Interpret YYYY-MM-DDTHH:mm in Asia/Yekaterinburg (UTC+05:00) and return UTC ISO string. */
export function parseUfaDateTimeInput(raw: string): string | null {
  const value = raw.trim()
  if (!value) return null
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(value)
  if (!match) return null
  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  const hour = Number(match[4])
  const minute = Number(match[5])
  if (month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || minute > 59) return null
  const utcMs = Date.UTC(year, month - 1, day, hour - 5, minute, 0, 0)
  const check = new Date(utcMs + 5 * 3600_000)
  if (
    check.getUTCFullYear() !== year ||
    check.getUTCMonth() + 1 !== month ||
    check.getUTCDate() !== day
  ) {
    return null
  }
  return new Date(utcMs).toISOString()
}

export function generatePromoCodeSuggestion(): string {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'
  const bytes = new Uint8Array(6)
  crypto.getRandomValues(bytes)
  const suffix = Array.from(bytes, (byte) => alphabet[byte % alphabet.length]).join('')
  return `SHAWARMA-${suffix}`
}

function parsePositiveDecimal(raw: string): number | null {
  const normalized = raw.trim().replace(',', '.')
  if (!/^\d+(?:\.\d{1,2})?$/.test(normalized)) return null
  const parsed = Number(normalized)
  return Number.isFinite(parsed) ? parsed : null
}

function parsePositiveInteger(raw: string): number | null {
  const trimmed = raw.trim()
  if (!/^\d+$/.test(trimmed)) return null
  const parsed = Number(trimmed)
  return Number.isSafeInteger(parsed) && parsed >= 1 ? parsed : null
}

export function buildPromoCreatePayload(
  draft: PromoFormDraft,
): { ok: true; data: PromoCodeCreate } | { ok: false; errors: Record<string, string> } {
  const errors: Record<string, string> = {}

  const normalizedCode = normalizePromoCode(draft.code)
  if (!/^[A-Za-z0-9_-]{3,32}$/.test(normalizedCode)) {
    errors.code = 'Укажите от 3 до 32 латинских букв, цифр, дефисов или подчёркиваний.'
  }

  const discountValue = parsePositiveDecimal(draft.discount_value)
  if (discountValue === null || discountValue < 0.01) {
    errors.discount_value = 'Укажите положительное число с точностью до сотых.'
  } else if (draft.discount_type === 'PERCENT' && discountValue > 100) {
    errors.discount_value = 'Процентная скидка не может превышать 100%.'
  } else if (discountValue > 99999999.99) {
    errors.discount_value = 'Скидка не может превышать 99 999 999,99 ₽.'
  }

  let userId: number | null = null
  if (draft.audienceMode === 'user') {
    const parsedUser = parsePositiveInteger(draft.user_id)
    if (parsedUser === null) {
      errors.user_id = 'Укажите положительный числовой ID клиента.'
    } else {
      userId = parsedUser
    }
  }

  let maxUses: number | null = null
  if (draft.usageMode === 'once') {
    maxUses = 1
  } else if (draft.usageMode === 'limited') {
    const parsedUses = parsePositiveInteger(draft.max_uses)
    if (parsedUses === null) {
      errors.max_uses = 'Укажите целое число использований от 1.'
    } else {
      maxUses = parsedUses
    }
  }

  let startsAt: string | null = null
  if (draft.starts_at.trim()) {
    startsAt = parseUfaDateTimeInput(draft.starts_at)
    if (!startsAt) errors.starts_at = 'Укажите корректную дату и время начала.'
  }

  let expiresAt: string | null = null
  if (draft.expires_at.trim()) {
    expiresAt = parseUfaDateTimeInput(draft.expires_at)
    if (!expiresAt) errors.expires_at = 'Укажите корректную дату и время окончания.'
  }

  if (startsAt && expiresAt && Date.parse(startsAt) >= Date.parse(expiresAt)) {
    errors.expires_at = 'Время окончания должно быть строго позже начала действия.'
  }

  if (Object.keys(errors).length) return { ok: false, errors }

  const candidate: PromoCodeCreate = {
    code: normalizedCode,
    discount_type: draft.discount_type,
    discount_value: discountValue!,
    ...(userId !== null ? { user_id: userId } : {}),
    ...(startsAt !== null ? { starts_at: startsAt } : {}),
    ...(expiresAt !== null ? { expires_at: expiresAt } : {}),
    ...(maxUses !== null ? { max_uses: maxUses } : {}),
  }

  const parsed = promoCodeCreateSchema.safeParse(candidate)
  if (!parsed.success) {
    const schemaErrors: Record<string, string> = {}
    for (const issue of parsed.error.issues) {
      schemaErrors[String(issue.path[0] ?? 'form')] = issue.message
    }
    return { ok: false, errors: schemaErrors }
  }

  return {
    ok: true,
    data: {
      code: parsed.data.code,
      discount_type: parsed.data.discount_type,
      discount_value: parsed.data.discount_value,
      ...(parsed.data.user_id !== undefined ? { user_id: parsed.data.user_id } : {}),
      ...(parsed.data.starts_at !== undefined ? { starts_at: parsed.data.starts_at } : {}),
      ...(parsed.data.expires_at !== undefined ? { expires_at: parsed.data.expires_at } : {}),
      ...(parsed.data.max_uses !== undefined ? { max_uses: parsed.data.max_uses } : {}),
    },
  }
}
