import {
  adminManagerCreateSchema,
  adminPlaceCreateSchema,
  safeIdSchema,
  type AdminManagerCreate,
  type AdminPlaceCreate,
} from '../../shared/api/models'

export const ADMIN_PASSWORD_KEY = 'shawarma.admin.password'

export function loadAdminPassword(): string {
  try {
    return sessionStorage.getItem(ADMIN_PASSWORD_KEY) ?? ''
  } catch {
    return ''
  }
}

export function saveAdminPassword(value: string) {
  try {
    if (value) sessionStorage.setItem(ADMIN_PASSWORD_KEY, value)
    else sessionStorage.removeItem(ADMIN_PASSWORD_KEY)
  } catch {
    // Keep working in-memory when browser storage is restricted.
  }
}

export interface AdminPlaceDraft {
  name: string
  address: string
  opening_time: string
  closing_time: string
}

export function createEmptyAdminPlaceDraft(): AdminPlaceDraft {
  return {
    name: '',
    address: '',
    opening_time: '09:00',
    closing_time: '22:00',
  }
}

export function validateAdminPlaceDraft(
  draft: AdminPlaceDraft,
): { ok: true; data: AdminPlaceCreate } | { ok: false; errors: Record<string, string> } {
  const parsed = adminPlaceCreateSchema.safeParse({
    name: draft.name,
    address: draft.address,
    opening_time: draft.opening_time.trim(),
    closing_time: draft.closing_time.trim(),
  })
  if (parsed.success) return { ok: true, data: parsed.data }
  const errors: Record<string, string> = {}
  for (const issue of parsed.error.issues) {
    const field = String(issue.path[0] ?? 'form')
    if (!errors[field]) errors[field] = issue.message
  }
  return { ok: false, errors }
}

export interface AdminManagerDraft {
  placeId: string
  username: string
  full_name: string
  password: string
}

export function createEmptyAdminManagerDraft(placeId = ''): AdminManagerDraft {
  return {
    placeId,
    username: '',
    full_name: '',
    password: '',
  }
}

export function validateAdminManagerDraft(
  draft: AdminManagerDraft,
):
  | { ok: true; placeId: number; data: AdminManagerCreate }
  | { ok: false; errors: Record<string, string> } {
  const errors: Record<string, string> = {}
  const parsedPlaceId = Number(draft.placeId)
  if (!safeIdSchema.safeParse(parsedPlaceId).success) {
    errors.placeId = 'Выберите точку из списка.'
  }

  const parsed = adminManagerCreateSchema.safeParse({
    username: draft.username,
    password: draft.password,
    full_name: draft.full_name,
  })
  if (!parsed.success) {
    for (const issue of parsed.error.issues) {
      const field = String(issue.path[0] ?? 'form')
      if (!errors[field]) errors[field] = issue.message
    }
  }

  if (Object.keys(errors).length || !parsed.success) return { ok: false, errors }
  return { ok: true, placeId: parsedPlaceId, data: parsed.data }
}
