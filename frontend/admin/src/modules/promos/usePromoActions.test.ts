import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createApp, defineComponent, type App } from 'vue'
import { type InfiniteData, QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../shared/api/errors'
import { tokenFixture } from '../../shared/api/fixtures.test-support'
import {
  createPlacePromoCode,
  disablePlacePromoCode,
  getPlacePromoCodes,
} from '../../shared/api/operations'
import type { Employee, PlacePromoCode, PlacePromoCodesPage } from '../../shared/api/models'
import { useSessionStore } from '../auth/session'
import { promoCommandStorageKey } from './commandState'
import { promoQueryKey } from './usePromos'
import { usePromoActions } from './usePromoActions'

vi.mock('../../shared/api/operations', () => ({
  getPlacePromoCodes: vi.fn(),
  createPlacePromoCode: vi.fn(),
  disablePlacePromoCode: vi.fn(),
  getCurrentEmployee: vi.fn(),
}))

const manager: Employee = {
  id: 2,
  place_id: 1,
  username: 'manager',
  full_name: 'Мария Волкова',
  role: 'MANAGER',
  is_active: true,
  created_at: '2026-11-11T10:00:00Z',
}

const existingPromo: PlacePromoCode = {
  promo_code_id: 1,
  code: 'SHAWARMA10',
  discount_type: 'PERCENT',
  discount_value: 10,
  user_id: null,
  starts_at: null,
  expires_at: null,
  max_uses: null,
  once_per_user: false,
  used_count: 2,
  created_at: '2026-11-11T10:00:00Z',
  disabled_at: null,
}

const unknown = () => new ApiError('Connection lost', { kind: 'network', outcomeUnknown: true })

let actions: ReturnType<typeof usePromoActions>
let cache: QueryClient
let app: App
let pinia: Pinia

beforeEach(() => {
  sessionStorage.clear()
  pinia = createPinia()
  setActivePinia(pinia)
  const session = useSessionStore()
  session.establish(
    tokenFixture({ sub: manager.username, full_name: manager.full_name, role: 'MANAGER' }),
  )
  session.profile = manager
  session.profileCheckedAt = Date.now()
  cache = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  app = createApp(
    defineComponent({
      setup() {
        actions = usePromoActions()
        return () => null
      },
    }),
  )
  app.use(pinia)
  app.use(VueQueryPlugin, { queryClient: cache })
  app.mount(document.createElement('div'))
  vi.mocked(getPlacePromoCodes)
    .mockReset()
    .mockResolvedValue({ items: [existingPromo], next_cursor: null })
  vi.mocked(createPlacePromoCode).mockReset()
  vi.mocked(disablePlacePromoCode).mockReset()
})

afterEach(() => {
  app.unmount()
  cache.clear()
  disposePinia(pinia)
  sessionStorage.clear()
})

describe('promo command coordination', () => {
  it('creates a promo code and clears pending state without retrying', async () => {
    vi.mocked(createPlacePromoCode).mockResolvedValueOnce({ promo_code_id: 9, code: 'LUNCH50' })

    const created = await actions.create({
      code: 'LUNCH50',
      discount_type: 'FIXED',
      discount_value: 50,
    })

    expect(created).toEqual({ promo_code_id: 9, code: 'LUNCH50' })
    expect(createPlacePromoCode).toHaveBeenCalledTimes(1)
    expect(actions.state.pending).toHaveLength(0)
  })

  it('recovers a lost create response via GET without repeating POST', async () => {
    const createdOnServer: PlacePromoCode = {
      ...existingPromo,
      promo_code_id: 9,
      code: 'LUNCH50',
      discount_type: 'FIXED',
      discount_value: 50,
    }
    vi.mocked(getPlacePromoCodes)
      .mockResolvedValueOnce({ items: [existingPromo], next_cursor: null })
      .mockResolvedValueOnce({ items: [createdOnServer, existingPromo], next_cursor: null })
    vi.mocked(createPlacePromoCode).mockRejectedValueOnce(unknown())

    const result = await actions.create({
      code: 'LUNCH50',
      discount_type: 'FIXED',
      discount_value: 50,
    })

    expect(result).toBeNull()
    expect(createPlacePromoCode).toHaveBeenCalledTimes(1)
    expect(actions.state.pending).toHaveLength(0)
    expect(actions.state.message).toContain('LUNCH50')
  })

  it('keeps pending create blocked until verified absent and explicitly acknowledged', async () => {
    vi.mocked(createPlacePromoCode).mockRejectedValueOnce(unknown())

    const result = await actions.create({
      code: 'NEWCODE',
      discount_type: 'PERCENT',
      discount_value: 15,
    })

    expect(result).toBeNull()
    expect(actions.state.pending).toHaveLength(1)
    expect(sessionStorage.getItem(promoCommandStorageKey)).toContain('NEWCODE')

    // Second submit without explicit acknowledgement is blocked.
    expect(
      await actions.create({ code: 'NEWCODE', discount_type: 'PERCENT', discount_value: 15 }),
    ).toBeNull()
    expect(createPlacePromoCode).toHaveBeenCalledTimes(1)

    actions.acknowledge(actions.state.pending[0]!)
    expect(actions.state.retryAllowed).toBe('create:NEWCODE')
  })

  it('records PROMO_CODE_ALREADY_EXISTS without leaving pending recovery state', async () => {
    vi.mocked(createPlacePromoCode).mockRejectedValueOnce(
      new ApiError('Exists', {
        status: 409,
        code: 'PROMO_CODE_ALREADY_EXISTS',
        kind: 'http',
        outcomeUnknown: false,
      }),
    )

    const result = await actions.create({
      code: 'SHAWARMA10',
      discount_type: 'PERCENT',
      discount_value: 10,
    })

    expect(result).toBeNull()
    expect(actions.state.pending).toHaveLength(0)
    expect(actions.state.failureCode).toBe('PROMO_CODE_ALREADY_EXISTS')
  })

  it('disables a promo code and updates cached pages', async () => {
    vi.mocked(disablePlacePromoCode).mockResolvedValueOnce(undefined)
    cache.setQueryData<InfiniteData<PlacePromoCodesPage, string | undefined>>(
      promoQueryKey(useSessionStore()),
      {
        pages: [{ items: [existingPromo], next_cursor: null }],
        pageParams: [undefined],
      },
    )

    const ok = await actions.disable(existingPromo)

    expect(ok).toBe(true)
    expect(disablePlacePromoCode).toHaveBeenCalledWith(1, 1)
    const cached = cache.getQueryData<InfiniteData<PlacePromoCodesPage, string | undefined>>(
      promoQueryKey(useSessionStore()),
    )
    expect(cached?.pages[0]?.items[0]?.disabled_at).not.toBeNull()
  })
})
