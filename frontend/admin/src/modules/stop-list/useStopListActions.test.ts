import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createApp, type App } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../shared/api/errors'
import { employeeFixture, tokenFixture } from '../../shared/api/fixtures.test-support'
import type { MenuItem, StopListItem, StopListResponse } from '../../shared/api/models'
import { getStopList, updateStopList } from '../../shared/api/operations'
import { useSessionStore } from '../auth/session'
import { menuQueryKey } from '../menu/useMenu'
import { stopListStorageKey } from './commandState'
import { stopListQueryKey, useStopList } from './useStopList'
import { useStopListActions } from './useStopListActions'

vi.mock('../../shared/api/operations', () => ({ getStopList: vi.fn(), updateStopList: vi.fn() }))

// Both sequences can contain ID 12. Neither toggle should affect the other one.
const dish: MenuItem = {
  id: 12,
  place_id: 1,
  photo: null,
  name: 'Шаурма',
  base_price: 270,
  category: 'SHAWARMA',
  is_available: true,
  is_archived: false,
  cooking_time: 5,
  modifiers: [{ id: 12, name: 'Сыр', price: 30, type: 'ADDON', is_available: true }],
}
const stopped = { ...dish, is_available: false }
const withoutCheese = {
  ...dish,
  modifiers: [{ ...dish.modifiers[0]!, is_available: false }],
}
const stopDish: StopListItem = { type: 'MENU_ITEM', id: 12, is_available: false }
const stopCheese: StopListItem = { type: 'MODIFIER', id: 12, is_available: false }
const confirmation = (command: StopListItem): StopListResponse => ({
  place_id: 1,
  updated_at: new Date().toISOString(),
  items: [command],
})
const lost = new ApiError('Timeout', { kind: 'timeout', outcomeUnknown: true })
const read = vi.mocked(getStopList)
const write = vi.mocked(updateStopList)
let app: App | undefined
let pinia: Pinia
let cache: QueryClient
let session: ReturnType<typeof useSessionStore>
let key: ReturnType<typeof stopListQueryKey>
let actions: ReturnType<typeof useStopListActions>

function mount({ manager = false, poll = false } = {}) {
  const role = manager ? 'MANAGER' : 'COOK'
  session.establish(tokenFixture({ role }))
  session.profile = employeeFixture({ role })
  session.profileCheckedAt = Date.now()
  key = stopListQueryKey(session)
  cache.setQueryData(key, [dish])
  app = createApp({
    setup() {
      if (poll) useStopList()
      actions = useStopListActions()
      return () => null
    },
  })
  app.use(pinia)
  app.use(VueQueryPlugin, { queryClient: cache })
  app.mount(document.createElement('div'))
}

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>((done) => {
    resolve = done
  })
  return { promise, resolve }
}

beforeEach(() => {
  vi.useFakeTimers()
  sessionStorage.clear()
  pinia = createPinia()
  setActivePinia(pinia)
  session = useSessionStore()
  cache = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: 3000 } } })
  read.mockReset().mockResolvedValue([dish])
  write.mockReset().mockImplementation(async (_, items) => confirmation(items[0]!))
})

afterEach(() => {
  app?.unmount()
  app = undefined
  cache.clear()
  disposePinia(pinia)
  sessionStorage.clear()
  vi.useRealTimers()
})

describe('stop-list coordination', () => {
  it.each([
    { command: stopDish, expected: stopped },
    { command: stopCheese, expected: withoutCheese },
  ])('updates only the confirmed $command.type in both caches', async ({ command, expected }) => {
    mount({ manager: true })
    const menuKey = menuQueryKey(session)
    const archived = { ...dish, id: 13, is_archived: true, modifiers: [] }
    const updatedAt = Date.now() - 20_000
    cache.setQueryData(menuKey, [dish, archived], { updatedAt })
    const cancel = vi.spyOn(cache, 'cancelQueries')
    read.mockResolvedValueOnce([dish]).mockResolvedValueOnce([expected])
    await actions.change(command)
    expect(cancel).toHaveBeenCalledWith({ queryKey: key })
    expect(cancel).toHaveBeenCalledWith({ queryKey: menuKey })
    expect(read).toHaveBeenCalledBefore(write)
    expect(read).toHaveBeenCalledTimes(2)
    expect(write).toHaveBeenCalledExactlyOnceWith(1, [command])
    expect(cache.getQueryData(key)).toEqual([expected])
    expect(cache.getQueryData(menuKey)).toEqual([expected, archived])
    expect(cache.getQueryState(menuKey)).toMatchObject({
      dataUpdatedAt: updatedAt,
      isInvalidated: true,
    })
    expect(actions.state.pending).toBeNull()
    expect(sessionStorage.getItem(stopListStorageKey)).toBeNull()
  })

  it('keeps the previous flags until confirmation and ignores concurrent taps', async () => {
    mount()
    const response = deferred<StopListResponse>()
    write.mockReturnValueOnce(response.promise)
    const first = actions.change(stopCheese)
    await actions.change(stopCheese)
    await vi.advanceTimersByTimeAsync(0)
    expect(actions.state.busy).toBe(true)
    expect(cache.getQueryData(key)).toEqual([dish])
    expect(JSON.parse(sessionStorage.getItem(stopListStorageKey)!)).toEqual({
      employeeId: 1,
      placeId: 1,
      username: 'cook',
      command: stopCheese,
    })
    await actions.change(stopDish)
    read.mockResolvedValueOnce([withoutCheese])
    response.resolve(confirmation(stopCheese))
    await first
    expect(write).toHaveBeenCalledOnce()
    expect(actions.state.busy).toBe(false)
    expect(cache.getQueryData(key)).toEqual([withoutCheese])
    expect(cache.getQueryData(menuQueryKey(session))).toBeUndefined()
  })

  it('shows that the position is no longer listed when it is archived during the write', async () => {
    mount()
    read.mockResolvedValueOnce([dish]).mockResolvedValueOnce([])
    await actions.change(stopDish)
    expect(write).toHaveBeenCalledExactlyOnceWith(1, [stopDish])
    expect(cache.getQueryData(key)).toEqual([])
    expect(actions.state.message).toContain('Позиции больше нет в стоп-листе')
    expect(actions.state.pending).toBeNull()
  })

  it('keeps a confirmed write separate from a failed refresh', async () => {
    mount()
    read.mockResolvedValueOnce([dish]).mockRejectedValueOnce(lost)
    await actions.change(stopDish)
    expect(write).toHaveBeenCalledOnce()
    expect(actions.state.failure).toContain('Изменение сохранено')
    expect(actions.state.pending).toBeNull()
    expect(cache.getQueryState(key)?.status).toBe('error')
  })

  it('blocks offline and stale data, missing selections and no-op changes', async () => {
    mount()
    const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    await actions.change(stopDish)
    expect(actions.state.failure).toContain('Обновите')
    online.mockReturnValue(true)
    await actions.change({ ...stopDish, id: 99 })
    await actions.change({ ...stopDish, is_available: true })
    await vi.advanceTimersByTimeAsync(30_001)
    await actions.change(stopDish)
    expect(actions.state.failure).toContain('Обновите')
    expect(read).not.toHaveBeenCalled()
    expect(write).not.toHaveBeenCalled()
  })

  it.each([
    { scenario: 'archived dish', current: [], command: stopDish },
    { scenario: 'removed modifier', current: [{ ...dish, modifiers: [] }], command: stopCheese },
    { scenario: 'renamed parent', current: [{ ...dish, name: 'Донер' }], command: stopCheese },
    {
      scenario: 'changed modifier type',
      current: [
        {
          ...dish,
          modifiers: [{ ...dish.modifiers[0]!, type: 'EXCLUSION', price: 0 }],
        } satisfies MenuItem,
      ],
      command: stopCheese,
    },
    { scenario: 'already changed', current: [stopped], command: stopDish },
  ])(
    'pre-reads and avoids overwriting another employee’s change ($scenario)',
    async ({ current, command }) => {
      mount()
      read.mockResolvedValueOnce(current)
      await actions.change(command)
      expect(cache.getQueryData(key)).toEqual(current)
      expect(actions.state.failure || actions.state.message).toBeTruthy()
      expect(actions.state.busy).toBe(false)
      expect(write).not.toHaveBeenCalled()
    },
  )

  it('distinguishes a failed pre-read and a refused POST from an uncertain result', async () => {
    mount()
    read.mockRejectedValueOnce(new ApiError('Offline', { kind: 'network' }))
    await actions.change(stopDish)
    expect(write).not.toHaveBeenCalled()
    expect(actions.state.pending).toBeNull()
    cache.setQueryData(key, [dish])
    write.mockRejectedValueOnce(new ApiError('Gone', { kind: 'http', status: 404 }))
    await actions.change(stopCheese)
    expect(actions.state.failureTarget).toEqual(stopCheese)
    expect(actions.state.failure).toContain('Обновите стоп-лист')
    expect(actions.state.pending).toBeNull()
    expect(cache.getQueryData(key)).toEqual([dish])
    expect(write).toHaveBeenCalledOnce()
  })

  it('does not send a command when the session changes during the pre-read', async () => {
    mount()
    const delayed = deferred<MenuItem[]>()
    read.mockReturnValueOnce(delayed.promise)
    const request = actions.change(stopDish)
    await vi.advanceTimersByTimeAsync(0)
    expect(read).toHaveBeenCalledOnce()
    session.establish(tokenFixture({ employee_id: 2, place_id: 2 }))
    delayed.resolve([dish])
    await request
    expect(write).not.toHaveBeenCalled()
    expect(actions.state.busy).toBe(false)
    expect(stopListQueryKey(session)).not.toEqual(key)
  })

  it('ignores a late confirmation and clears the marker on session change', async () => {
    mount()
    const response = deferred<StopListResponse>()
    write.mockReturnValueOnce(response.promise)
    const pending = actions.change(stopDish)
    await vi.advanceTimersByTimeAsync(0)
    expect(actions.state.pending).toEqual(stopDish)
    session.establish(tokenFixture({ employee_id: 2 }))
    response.resolve(confirmation(stopDish))
    await pending
    expect(actions.state.message).toBe('')
    expect(actions.state.pending).toBeNull()
    expect(sessionStorage.getItem(stopListStorageKey)).toBeNull()
    expect(cache.getQueryData(stopListQueryKey(session))).toBeUndefined()
    expect(cache.getQueryData(key)).toEqual([dish])
  })

  it('finishes an explicit change even if the screen closes during the pre-read', async () => {
    mount({ poll: true })
    await vi.advanceTimersByTimeAsync(0)
    const delayed = deferred<MenuItem[]>()
    read.mockReturnValueOnce(delayed.promise)
    const saving = actions.change(stopDish)
    await vi.advanceTimersByTimeAsync(0)
    expect(read).toHaveBeenCalledTimes(2)
    app!.unmount()
    app = undefined
    read.mockResolvedValueOnce([stopped])
    delayed.resolve([dish])
    await saving
    expect(write).toHaveBeenCalledExactlyOnceWith(1, [stopDish])
    expect(cache.getQueryData(key)).toEqual([stopped])
    expect(actions.state.busy).toBe(false)
  })

  it('polls the same session key every 15 seconds and pauses during a write', async () => {
    mount({ poll: true })
    await vi.advanceTimersByTimeAsync(14_999)
    expect(read).toHaveBeenCalledOnce()
    await vi.advanceTimersByTimeAsync(1)
    expect(read).toHaveBeenCalledTimes(2)
    const response = deferred<StopListResponse>()
    write.mockReturnValueOnce(response.promise)
    const pending = actions.change(stopDish)
    await vi.advanceTimersByTimeAsync(31_000)
    expect(read).toHaveBeenCalledTimes(3)
    read.mockResolvedValue([stopped])
    response.resolve(confirmation(stopDish))
    await pending
    await vi.advanceTimersByTimeAsync(0)
    expect(read).toHaveBeenCalledTimes(4)
    expect(cache.getQueryData(key)).toEqual([stopped])
    expect(write).toHaveBeenCalledOnce()
  })
})

describe('stop-list recovery', () => {
  it('checks again after a stale first read without replaying the POST', async () => {
    mount()
    write.mockRejectedValueOnce(lost)
    read
      .mockResolvedValueOnce([dish])
      .mockResolvedValueOnce([dish])
      .mockResolvedValue([withoutCheese])
    const pending = actions.change(stopCheese)
    await vi.advanceTimersByTimeAsync(100)
    expect(actions.state.checking).toBe(true)
    expect(actions.state.pending).toEqual(stopCheese)
    const leave = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(leave)
    expect(leave.defaultPrevented).toBe(true)
    await actions.verify()
    await actions.change(stopDish)
    await vi.advanceTimersByTimeAsync(1500)
    await pending
    expect(write).toHaveBeenCalledOnce()
    expect(read).toHaveBeenCalledTimes(3)
    expect(actions.state.pending).toBeNull()
    expect(cache.getQueryData(key)).toEqual([withoutCheese])
  })

  it('requires explicit acknowledgement after three unchanged reads', async () => {
    mount()
    write.mockRejectedValueOnce(lost)
    const pending = actions.change(stopDish)
    await vi.advanceTimersByTimeAsync(5000)
    await pending
    expect(read).toHaveBeenCalledTimes(4)
    expect(actions.state.canAcknowledge).toBe(true)
    await actions.change(stopCheese)
    expect(actions.state.pending).toEqual(stopDish)
    actions.acknowledge()
    expect(actions.state.pending).toBeNull()
    expect(sessionStorage.getItem(stopListStorageKey)).toBeNull()
    expect(write).toHaveBeenCalledOnce()
  })

  it('rechecks stale data before allowing acknowledgement', async () => {
    mount()
    actions.state.remember(stopDish)
    const pending = actions.verify()
    await vi.advanceTimersByTimeAsync(5000)
    await pending
    expect(actions.state.canAcknowledge).toBe(true)
    await vi.advanceTimersByTimeAsync(31_000)
    read.mockResolvedValueOnce([])
    actions.acknowledge()
    expect(actions.state.checking).toBe(true)
    expect(actions.state.pending).toEqual(stopDish)
    await vi.advanceTimersByTimeAsync(0)
    expect(actions.state.pending).toBeNull()
    expect(cache.getQueryData(key)).toEqual([])
    expect(write).not.toHaveBeenCalled()
  })

  it('recovers the same employee’s saved command on reconnect using only GET', async () => {
    sessionStorage.setItem(
      stopListStorageKey,
      JSON.stringify({
        employeeId: 1,
        placeId: 1,
        username: 'cook',
        command: stopDish,
      }),
    )
    const online = vi.spyOn(navigator, 'onLine', 'get').mockReturnValue(false)
    mount()
    expect(actions.state.pending).toEqual(stopDish)
    expect(read).not.toHaveBeenCalled()
    online.mockReturnValue(true)
    read.mockRejectedValueOnce(new ApiError('Offline', { kind: 'network' }))
    window.dispatchEvent(new Event('online'))
    await vi.advanceTimersByTimeAsync(0)
    expect(actions.state.pending).toEqual(stopDish)
    expect(actions.state.failure).toBeTruthy()
    actions.acknowledge()
    expect(actions.state.pending).toEqual(stopDish)
    read.mockResolvedValueOnce([stopped])
    await actions.verify()
    expect(actions.state.pending).toBeNull()
    expect(write).not.toHaveBeenCalled()
  })

  it.each([
    { employeeId: 2 },
    { placeId: 2 },
    { username: 'other' },
    { command: { ...stopDish, id: -1 } },
  ])('discards foreign or invalid markers (%j)', (overrides) => {
    sessionStorage.setItem(
      stopListStorageKey,
      JSON.stringify({
        employeeId: 1,
        placeId: 1,
        username: 'cook',
        command: stopDish,
        ...overrides,
      }),
    )
    mount()
    expect(actions.state.pending).toBeNull()
    expect(sessionStorage.getItem(stopListStorageKey)).toBeNull()
    expect(read).not.toHaveBeenCalled()
    expect(write).not.toHaveBeenCalled()
  })
})
