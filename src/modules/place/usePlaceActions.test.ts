import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createApp, defineComponent, type App } from 'vue'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../shared/api/errors'
import { tokenFixture } from '../../shared/api/fixtures.test-support'
import {
  getManagedPlace,
  pausePlace,
  resumePlace,
  updatePlaceCoordinates,
  updatePlaceSchedule,
} from '../../shared/api/operations'
import type { ManagedPlace } from '../../shared/api/models'
import { useSessionStore } from '../auth/session'
import { pendingPlaceStorageKey, usePlaceCommandState } from './commandState'
import { usePlaceActions } from './usePlaceActions'

vi.mock('../../shared/api/operations', () => ({
  getManagedPlace: vi.fn(),
  pausePlace: vi.fn(),
  resumePlace: vi.fn(),
  updatePlaceCoordinates: vi.fn(),
  updatePlaceSchedule: vi.fn(),
  uploadPlacePhoto: vi.fn(),
  removePlacePhoto: vi.fn(),
}))

const placeFixture = (changes: Partial<ManagedPlace> = {}): ManagedPlace => ({
  place_id: 1,
  photo: null,
  coordinates: null,
  name: 'Точка у Вуза',
  opening_time: '10:00',
  closing_time: '22:00',
  status: 'OPEN',
  paused_until: null,
  ...changes,
})
function installManager() {
  const session = useSessionStore()
  session.establish(tokenFixture({ role: 'MANAGER', sub: 'manager' }))
  session.profile = {
    id: 1,
    place_id: 1,
    username: 'manager',
    full_name: 'Менеджер',
    role: 'MANAGER',
    is_active: true,
    created_at: '2026-11-11T00:00:00Z',
  }
  session.profileCheckedAt = Date.now()
  return session
}
let app: App
let pinia: Pinia
let cache: QueryClient
let actions: ReturnType<typeof usePlaceActions>
let key: unknown[]

beforeEach(() => {
  vi.clearAllMocks()
  sessionStorage.clear()
  pinia = createPinia()
  setActivePinia(pinia)
  const session = installManager()
  cache = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  key = ['session', session.generation, 'management', session.accessGeneration, 1, 'place']
  cache.setQueryData(key, placeFixture())
  vi.mocked(getManagedPlace).mockReset().mockResolvedValue(placeFixture())
  vi.mocked(pausePlace).mockReset()
  vi.mocked(resumePlace).mockReset()
  vi.mocked(updatePlaceCoordinates).mockReset()
  vi.mocked(updatePlaceSchedule).mockReset()
  app = createApp(
    defineComponent({
      setup() {
        actions = usePlaceActions()
        return () => null
      },
    }),
  )
  app.use(pinia)
  app.use(VueQueryPlugin, { queryClient: cache })
  app.mount(document.createElement('div'))
})
afterEach(() => {
  app.unmount()
  disposePinia(pinia)
  cache.clear()
  vi.useRealTimers()
  sessionStorage.clear()
})

describe('place commands', () => {
  it('does not overwrite a separately changed opening hour', async () => {
    vi.mocked(getManagedPlace).mockResolvedValue(placeFixture({ opening_time: '09:00' }))
    vi.mocked(updatePlaceSchedule).mockResolvedValue(
      placeFixture({ opening_time: '09:00', closing_time: '23:00' }),
    )
    await actions.saveSchedule(placeFixture(), placeFixture({ closing_time: '23:00' }))
    expect(updatePlaceSchedule).toHaveBeenCalledExactlyOnceWith(1, { closing_time: '23:00' })
    expect(cache.getQueryData<ManagedPlace>(key)?.opening_time).toBe('09:00')
  })

  it('requires review when the edited hour changed before saving', async () => {
    vi.mocked(getManagedPlace).mockResolvedValue(placeFixture({ closing_time: '21:00' }))
    await actions.saveSchedule(placeFixture(), placeFixture({ closing_time: '23:00' }))
    expect(updatePlaceSchedule).not.toHaveBeenCalled()
    expect(actions.conflict.value?.closing_time).toBe('21:00')
    expect(actions.failure.value).toContain('другим сотрудником')
  })

  it('checks the complete current pair before sending a partial schedule', async () => {
    vi.mocked(getManagedPlace).mockResolvedValue(placeFixture({ opening_time: '21:00' }))
    await actions.saveSchedule(placeFixture(), placeFixture({ closing_time: '20:00' }))
    expect(updatePlaceSchedule).not.toHaveBeenCalled()
    expect(actions.conflict.value?.opening_time).toBe('21:00')
  })

  it('recovers a lost schedule response by reading, without repeating PATCH', async () => {
    vi.mocked(updatePlaceSchedule).mockRejectedValue(
      new ApiError('Lost response', { kind: 'network', outcomeUnknown: true }),
    )
    vi.mocked(getManagedPlace)
      .mockResolvedValueOnce(placeFixture())
      .mockResolvedValue(placeFixture({ closing_time: '23:00' }))
    await actions.saveSchedule(placeFixture(), placeFixture({ closing_time: '23:00' }))
    expect(updatePlaceSchedule).toHaveBeenCalledTimes(1)
    expect(getManagedPlace).toHaveBeenCalledTimes(2)
    expect(actions.pending.value).toBeNull()
    expect(actions.message.value).toContain('проверено')
    expect(sessionStorage.getItem(pendingPlaceStorageKey)).toBeNull()
  })

  it('keeps an old read uncertain and blocks another command until explicit acknowledgement', async () => {
    vi.useFakeTimers()
    vi.mocked(pausePlace).mockRejectedValue(
      new ApiError('Lost response', { kind: 'timeout', outcomeUnknown: true }),
    )
    const sent = actions.pause(15)
    await vi.advanceTimersByTimeAsync(5000)
    await sent
    expect(actions.pending.value?.kind).toBe('pause')
    expect(actions.verificationCount.value).toBe(3)
    expect(sessionStorage.getItem(pendingPlaceStorageKey)).toContain('pause')
    await actions.pause(30)
    expect(pausePlace).toHaveBeenCalledTimes(1)
    actions.acknowledge()
    expect(actions.pending.value).toBeNull()
    vi.useRealTimers()
  })

  it('does not claim OPEN when resume returns CLOSED', async () => {
    vi.mocked(getManagedPlace).mockResolvedValue(placeFixture({ status: 'PAUSED' }))
    vi.mocked(resumePlace).mockResolvedValue({ place_id: 1, status: 'CLOSED', paused_until: null })
    await actions.resume()
    expect(cache.getQueryData<ManagedPlace>(key)?.status).toBe('CLOSED')
    expect(cache.getQueryData<ManagedPlace>(key)?.opening_time).toBe('10:00')
    expect(actions.message.value).not.toContain('открыт')
  })

  it('does not send pause after preflight discovers a closed point', async () => {
    vi.mocked(getManagedPlace).mockResolvedValue(placeFixture({ status: 'CLOSED' }))
    await actions.pause(15)
    expect(pausePlace).not.toHaveBeenCalled()
    expect(actions.failure.value).toContain('нельзя приостановить')
  })

  it('ignores a late success after manager access is revoked', async () => {
    let resolve!: (value: ManagedPlace) => void
    vi.mocked(updatePlaceSchedule).mockImplementation(
      () =>
        new Promise((done) => {
          resolve = done
        }),
    )
    const sent = actions.saveSchedule(placeFixture(), placeFixture({ closing_time: '23:00' }))
    await vi.waitFor(() => expect(updatePlaceSchedule).toHaveBeenCalledTimes(1))
    useSessionStore().denyManagement()
    resolve(placeFixture({ closing_time: '23:00' }))
    await sent
    expect(actions.message.value).toBe('')
    expect(actions.pending.value).toBeNull()
    expect(cache.getQueryData<ManagedPlace>(key)?.closing_time).toBe('22:00')
  })

  it('saves and clears place coordinates and recovers from 409 or lost response', async () => {
    const nextCoords = { latitude: 54.735147, longitude: 55.958727 }
    vi.mocked(updatePlaceCoordinates).mockResolvedValue(placeFixture({ coordinates: nextCoords }))
    const saved = await actions.saveCoordinates(null, nextCoords)
    expect(saved?.coordinates).toEqual(nextCoords)
    expect(updatePlaceCoordinates).toHaveBeenCalledWith(1, {
      coordinates: nextCoords,
      expected_coordinates: null,
    })

    // 409 conflict refreshes latest place into coordinatesConflict
    const serverCoords = { latitude: 54.7, longitude: 55.9 }
    vi.mocked(getManagedPlace)
      .mockResolvedValueOnce(placeFixture({ coordinates: nextCoords }))
      .mockResolvedValueOnce(placeFixture({ coordinates: serverCoords }))
    vi.mocked(updatePlaceCoordinates).mockRejectedValueOnce(
      new ApiError('Conflict', { kind: 'http', status: 409, code: 'PLACE_COORDINATES_CONFLICT' }),
    )
    await actions.saveCoordinates(nextCoords, null)
    expect(actions.coordinatesConflict.value?.coordinates).toEqual(serverCoords)

    // Lost response verifies by comparing current coordinates with desired coordinates
    vi.mocked(getManagedPlace)
      .mockResolvedValueOnce(placeFixture({ coordinates: serverCoords }))
      .mockResolvedValueOnce(placeFixture({ coordinates: null }))
    vi.mocked(updatePlaceCoordinates).mockRejectedValueOnce(
      new ApiError('Lost', { kind: 'network', outcomeUnknown: true }),
    )
    await actions.saveCoordinates(serverCoords, null)
    expect(actions.pending.value).toBeNull()
    expect(actions.message.value).toContain('проверено')
  })
})

describe('place command recovery', () => {
  it('restores only a validated marker for the same authenticated point', async () => {
    usePlaceCommandState().remember({ kind: 'schedule', patch: { closing_time: '23:00' } })
    const otherPinia = createPinia()
    setActivePinia(otherPinia)
    await useSessionStore().restore()
    expect(usePlaceCommandState().pending).toEqual({
      kind: 'schedule',
      patch: { closing_time: '23:00' },
    })
    disposePinia(otherPinia)
    setActivePinia(pinia)
  })
  it('rejects corrupted persisted commands instead of replaying them', async () => {
    sessionStorage.setItem(
      pendingPlaceStorageKey,
      JSON.stringify({
        employeeId: 1,
        placeId: 1,
        username: 'manager',
        placeIdCheck: 1,
        command: { kind: 'schedule', patch: {} },
      }),
    )
    const otherPinia = createPinia()
    setActivePinia(otherPinia)
    await useSessionStore().restore()
    expect(usePlaceCommandState().pending).toBeNull()
    expect(sessionStorage.getItem(pendingPlaceStorageKey)).toBeNull()
    disposePinia(otherPinia)
    setActivePinia(pinia)
  })
})
