import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createApp, defineComponent, type App } from 'vue'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../shared/api/errors'
import { tokenFixture } from '../../shared/api/fixtures.test-support'
import {
  createMenuItem,
  createMenuModifier,
  getManagedMenu,
  removeMenuItemPhoto,
  updateMenuItem,
  updateMenuModifier,
  uploadMenuItemPhoto,
} from '../../shared/api/operations'
import type { Employee, MenuItem, MenuModifier } from '../../shared/api/models'
import { useSessionStore } from '../auth/session'
import { useMenuActions } from './useMenuActions'
import { menuCommandStorageKey } from './commandState'
import { menuQueryKey } from './useMenu'
import { stopListQueryKey } from '../stop-list/useStopList'

vi.mock('../../shared/api/operations', () => ({
  getManagedMenu: vi.fn(),
  createMenuItem: vi.fn(),
  updateMenuItem: vi.fn(),
  createMenuModifier: vi.fn(),
  updateMenuModifier: vi.fn(),
  uploadMenuItemPhoto: vi.fn(),
  removeMenuItemPhoto: vi.fn(),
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

const existingDish: MenuItem = {
  id: 1,
  place_id: 1,
  photo: null,
  name: 'Шаурма классическая',
  description: null,
  base_price: 270,
  category: 'SHAWARMA',
  is_available: true,
  is_archived: false,
  cooking_time: 5,
  modifiers: [],
}

const unknown = () => new ApiError('Connection lost', { kind: 'network', outcomeUnknown: true })

let actions: ReturnType<typeof useMenuActions>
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
        actions = useMenuActions()
        return () => null
      },
    }),
  )
  app.use(pinia)
  app.use(VueQueryPlugin, { queryClient: cache })
  app.mount(document.createElement('div'))
  vi.mocked(getManagedMenu).mockReset().mockResolvedValue([existingDish])
  vi.mocked(createMenuItem).mockReset()
  vi.mocked(updateMenuItem).mockReset()
  vi.mocked(createMenuModifier).mockReset()
  vi.mocked(updateMenuModifier).mockReset()
})

afterEach(() => {
  app.unmount()
  cache.clear()
  disposePinia(pinia)
  sessionStorage.clear()
})

describe('menu command coordination', () => {
  it('invalidates the stop list on archive without changing availability', async () => {
    const key = stopListQueryKey(useSessionStore())
    cache.setQueryData(key, [existingDish])
    vi.mocked(updateMenuItem).mockResolvedValueOnce({ ...existingDish, is_archived: true })
    const result = await actions.updateItem(existingDish, { is_archived: true })
    expect(result?.is_available).toBe(true)
    expect(cache.getQueryState(key)?.isInvalidated).toBe(true)
  })

  it('creates a dish and updates query cache without repeating requests', async () => {
    const created: MenuItem = {
      ...existingDish,
      id: 12,
      name: 'Шаурма Барбекю XL',
      base_price: 350,
    }
    vi.mocked(createMenuItem).mockResolvedValueOnce(created)

    const result = await actions.createItem({
      name: 'Шаурма Барбекю XL',
      description: null,
      base_price: 350,
      category: 'SHAWARMA',
      cooking_time: 5,
    })

    expect(result).toEqual(created)
    expect(createMenuItem).toHaveBeenCalledTimes(1)
    expect(actions.state.pending).toHaveLength(0)
    const cached = cache.getQueryData<MenuItem[]>(menuQueryKey(useSessionStore()))
    expect(cached?.some((item) => item.id === 12)).toBe(true)
  })

  it('recovers a lost create response via GET without repeating POST', async () => {
    const createdOnServer: MenuItem = {
      ...existingDish,
      id: 15,
      name: 'Шаурма Барбекю',
      base_price: 330,
    }
    vi.mocked(getManagedMenu)
      .mockResolvedValueOnce([existingDish])
      .mockResolvedValueOnce([existingDish, createdOnServer])
    vi.mocked(createMenuItem).mockRejectedValueOnce(unknown())

    const result = await actions.createItem({
      name: 'Шаурма Барбекю',
      description: null,
      base_price: 330,
      category: 'SHAWARMA',
      cooking_time: 5,
    })

    expect(result).toBeNull()
    expect(createMenuItem).toHaveBeenCalledTimes(1)
    expect(getManagedMenu).toHaveBeenCalledTimes(2)
    expect(actions.state.pending).toHaveLength(1)
    expect(actions.state.verified['create-item']?.matchedItemId).toBe(15)
    expect(sessionStorage.getItem(menuCommandStorageKey)).toContain('Шаурма Барбекю')
  })

  it('adds a modifier to an existing dish and updates the cached dish', async () => {
    const stopList = stopListQueryKey(useSessionStore())
    cache.setQueryData(stopList, [existingDish])
    const modifier: MenuModifier = {
      id: 102,
      name: 'Сыр',
      price: 40,
      type: 'ADDON',
      is_available: true,
    }
    vi.mocked(createMenuModifier).mockResolvedValueOnce(modifier)
    cache.setQueryData(menuQueryKey(useSessionStore()), [existingDish])

    const result = await actions.addModifier(1, { name: 'Сыр', type: 'ADDON', price: 40 })

    expect(result).toEqual(modifier)
    const cached = cache.getQueryData<MenuItem[]>(menuQueryKey(useSessionStore()))
    expect(cached?.[0]?.modifiers).toEqual([modifier])
    expect(cache.getQueryState(stopList)?.isInvalidated).toBe(true)
  })

  it('preserves pending state if modifier POST outcome is unknown and allows retry only if absent', async () => {
    vi.mocked(getManagedMenu).mockResolvedValue([existingDish])
    vi.mocked(createMenuModifier).mockRejectedValueOnce(unknown())

    const result = await actions.addModifier(1, { name: 'Без лука', type: 'EXCLUSION', price: 0 })

    expect(result).toBeNull()
    expect(createMenuModifier).toHaveBeenCalledTimes(1)
    const pending = actions.state.pending.find((entry) => entry.key === 'create-modifier:1')
    expect(pending).toBeDefined()
    actions.acknowledge(pending!)
    expect(actions.state.retryAllowed).toBe('create-modifier:1')
  })

  it('uploads and removes a dish photo while updating the cached menu item', async () => {
    const file = new File([new Uint8Array([0xff, 0xd8, 0xff, 0xe0])], 'dish.jpg', {
      type: 'image/jpeg',
    })
    vi.mocked(uploadMenuItemPhoto).mockResolvedValueOnce({
      photo_id: '58c656af-778f-4c21-940b-fc5645f18e98',
      content_type: 'image/jpeg',
      size_bytes: 4,
      width: 1200,
      height: 800,
    })
    vi.mocked(removeMenuItemPhoto).mockResolvedValueOnce(undefined)
    cache.setQueryData(menuQueryKey(useSessionStore()), [existingDish])

    expect(await actions.uploadPhoto(1, file)).toBe(true)
    expect(cache.getQueryData<MenuItem[]>(menuQueryKey(useSessionStore()))?.[0]?.photo).toEqual({
      url: '/api/v1/media/58c656af-778f-4c21-940b-fc5645f18e98',
      width: 1200,
      height: 800,
    })

    expect(await actions.removePhoto(1)).toBe(true)
    expect(cache.getQueryData<MenuItem[]>(menuQueryKey(useSessionStore()))?.[0]?.photo).toBeNull()
  })
})
