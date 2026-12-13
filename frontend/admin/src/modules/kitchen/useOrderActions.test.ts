/* eslint-disable vue/one-component-per-file -- The tests mount two routes to verify shared command state. */
import { createPinia, getActivePinia, setActivePinia } from 'pinia'
import { createApp, defineComponent, type App } from 'vue'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../shared/api/errors'
import { employeeFixture, orderFixture, tokenFixture } from '../../shared/api/fixtures.test-support'
import { changeOrderStatus, getOrder } from '../../shared/api/operations'
import type { KitchenOrder } from '../../shared/api/models'
import { useSessionStore } from '../auth/session'
import { useOrderActions } from './useOrderActions'

vi.mock('../../shared/api/operations', () => ({ changeOrderStatus: vi.fn(), getOrder: vi.fn() }))

let cleanup: () => void
let leaveRoute: () => void
let extraApps: App[]
let actions: ReturnType<typeof useOrderActions>
let cache: QueryClient
let queueKey: readonly unknown[]
let orderKey: readonly unknown[]

beforeEach(() => {
  extraApps = []
  const pinia = createPinia()
  setActivePinia(pinia)
  sessionStorage.clear()
  useSessionStore().establish(tokenFixture())
  useSessionStore().profile = employeeFixture()
  useSessionStore().profileCheckedAt = Date.now()
  cache = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  queueKey = ['session', useSessionStore().generation, 'queue', 1]
  orderKey = ['session', useSessionStore().generation, 'order', 1, 105]
  cache.setQueryData(queueKey, [orderFixture()])
  const app = createApp(
    defineComponent({
      setup() {
        actions = useOrderActions()
        return () => null
      },
    }),
  )
  app.use(pinia)
  app.use(VueQueryPlugin, { queryClient: cache })
  app.mount(document.createElement('div'))
  let mounted = true
  leaveRoute = () => {
    if (mounted) app.unmount()
    mounted = false
  }
  cleanup = () => {
    leaveRoute()
    extraApps.forEach((extra) => extra.unmount())
    cache.clear()
  }
  vi.mocked(changeOrderStatus).mockReset()
  vi.mocked(getOrder).mockReset()
})

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  useSessionStore().logout()
})

const cooking = () =>
  orderFixture({ status: 'COOKING', cooking_started_at: '2026-11-11T10:01:00Z' })
const unknownResult = () =>
  new ApiError('Connection lost', { kind: 'network', outcomeUnknown: true })

describe('kitchen command coordination', () => {
  it('verifies a lost response through GET without repeating the mutation', async () => {
    vi.mocked(changeOrderStatus).mockRejectedValue(unknownResult())
    vi.mocked(getOrder).mockResolvedValue(cooking())
    await actions.execute(orderFixture(), { status: 'COOKING' })
    expect(changeOrderStatus).toHaveBeenCalledOnce()
    expect(getOrder).toHaveBeenCalledExactlyOnceWith(105)
    expect(actions.uncertain.value).toBeNull()
    expect(actions.message.value).toContain('Состояние проверено')
    expect(cache.getQueryData<KitchenOrder>(orderKey)?.status).toBe('COOKING')
    expect(cache.getQueryData<KitchenOrder[]>(queueKey)?.[0]?.status).toBe('COOKING')
  })

  it('does not interpret the first old GET as a failed mutation', async () => {
    vi.useFakeTimers()
    vi.mocked(changeOrderStatus).mockRejectedValue(unknownResult())
    vi.mocked(getOrder).mockResolvedValueOnce(orderFixture()).mockResolvedValueOnce(cooking())
    const pending = actions.execute(orderFixture(), { status: 'COOKING' })
    await vi.advanceTimersByTimeAsync(1600)
    await pending
    expect(changeOrderStatus).toHaveBeenCalledOnce()
    expect(getOrder).toHaveBeenCalledTimes(2)
    expect(actions.uncertain.value).toBeNull()
    vi.useRealTimers()
  })

  it('requires explicit acknowledgement after three unchanged successful reads', async () => {
    vi.useFakeTimers()
    vi.mocked(changeOrderStatus).mockRejectedValue(unknownResult())
    vi.mocked(getOrder).mockResolvedValue(orderFixture())
    const pending = actions.execute(orderFixture(), { status: 'COOKING' })
    await vi.advanceTimersByTimeAsync(5000)
    await pending
    expect(actions.uncertain.value).not.toBeNull()
    expect(actions.verificationCount.value).toBe(3)
    await actions.execute(orderFixture(), { status: 'COOKING' })
    expect(changeOrderStatus).toHaveBeenCalledOnce()
    actions.acknowledge()
    expect(actions.uncertain.value).toBeNull()
    vi.useRealTimers()
  })

  it('refreshes a documented 409 and preserves the conflict explanation', async () => {
    vi.mocked(changeOrderStatus).mockRejectedValue(
      new ApiError('Conflict', {
        kind: 'http',
        status: 409,
        code: 'ORDER_STATUS_TRANSITION_NOT_ALLOWED',
      }),
    )
    vi.mocked(getOrder).mockResolvedValue(cooking())
    await actions.execute(orderFixture(), { status: 'COOKING' })
    expect(getOrder).toHaveBeenCalledOnce()
    expect(actions.failure.value).toContain('Заказ уже изменился')
    expect(actions.uncertain.value).toBeNull()
    expect(cache.getQueryData<KitchenOrder>(orderKey)?.status).toBe('COOKING')
  })

  it('does not submit under a new employee after waiting for cancelled queries', async () => {
    let release: () => void = () => undefined
    const cancel = vi.spyOn(cache, 'cancelQueries').mockReturnValue(
      new Promise<void>((resolve) => {
        release = resolve
      }),
    )
    const pending = actions.execute(orderFixture(), { status: 'COOKING' })
    await vi.waitFor(() => expect(cancel).toHaveBeenCalledOnce())
    useSessionStore().logout()
    useSessionStore().establish(tokenFixture({ employee_id: 2, role: 'MANAGER' }))
    release()
    expect(await pending).toBe(false)
    expect(changeOrderStatus).not.toHaveBeenCalled()
    expect(actions.busyId.value).toBeNull()
  })

  it('releases the busy flag if cancelling queries fails', async () => {
    vi.spyOn(cache, 'cancelQueries').mockRejectedValue(new Error('Cancelled query failed'))
    expect(await actions.execute(orderFixture(), { status: 'COOKING' })).toBe(false)
    expect(actions.busyId.value).toBeNull()
    expect(changeOrderStatus).not.toHaveBeenCalled()
  })

  it('checks freshness again immediately before the command', async () => {
    cache.setQueryData(queueKey, [orderFixture()], { updatedAt: Date.now() - 31_000 })
    await actions.execute(orderFixture(), { status: 'COOKING' })
    expect(changeOrderStatus).not.toHaveBeenCalled()
    expect(actions.failure.value).toContain('Данные устарели')
    vi.useRealTimers()
  })

  it('checks order freshness after waiting for profile verification', async () => {
    vi.useFakeTimers()
    vi.spyOn(useSessionStore(), 'ensureProfile').mockImplementation(async () => {
      vi.setSystemTime(Date.now() + 31_000)
      return employeeFixture()
    })
    await actions.execute(orderFixture(), { status: 'COOKING' })
    expect(changeOrderStatus).not.toHaveBeenCalled()
    expect(actions.failure.value).toContain('Данные устарели')
    vi.useRealTimers()
  })

  it('does not mark the entire queue fresh after verifying just one order', async () => {
    const previousUpdate = Date.now() - 20_000
    cache.setQueryData(queueKey, [orderFixture(), orderFixture({ order_id: 106 })], {
      updatedAt: previousUpdate,
    })
    vi.mocked(changeOrderStatus).mockRejectedValue(unknownResult())
    vi.mocked(getOrder).mockResolvedValue(cooking())
    await actions.execute(orderFixture(), { status: 'COOKING' })
    expect(cache.getQueryState(queueKey)?.dataUpdatedAt).toBe(previousUpdate)
    expect(cache.getQueryState(orderKey)?.dataUpdatedAt).toBeGreaterThan(previousUpdate)
  })

  it('waits for confirmation and blocks simultaneous changes', async () => {
    let resolve: (value: KitchenOrder) => void = () => undefined
    vi.mocked(changeOrderStatus).mockReturnValue(
      new Promise<KitchenOrder>((done) => {
        resolve = done
      }),
    )
    const pending = actions.execute(orderFixture(), { status: 'COOKING' })
    await vi.waitFor(() => expect(changeOrderStatus).toHaveBeenCalledOnce())
    expect(cache.getQueryData<KitchenOrder[]>(queueKey)?.[0]?.status).toBe('ACCEPTED')
    expect(await actions.execute(orderFixture(), { status: 'COOKING' })).toBe(false)
    resolve(cooking())
    expect(await pending).toBe(true)
    expect(changeOrderStatus).toHaveBeenCalledOnce()
  })

  it('keeps an unresolved command blocked when changing routes', async () => {
    let finishRead: (order: KitchenOrder) => void = () => undefined
    vi.mocked(changeOrderStatus).mockRejectedValue(unknownResult())
    vi.mocked(getOrder).mockReturnValue(
      new Promise<KitchenOrder>((resolve) => {
        finishRead = resolve
      }),
    )
    const pending = actions.execute(orderFixture(), { status: 'COOKING' })
    await vi.waitFor(() => expect(getOrder).toHaveBeenCalledOnce())
    leaveRoute()
    let nextActions: ReturnType<typeof useOrderActions> | undefined
    const nextApp = createApp(
      defineComponent({
        setup() {
          nextActions = useOrderActions()
          return () => null
        },
      }),
    )
    const pinia = getActivePinia()
    if (!pinia) throw new Error('Expected active session')
    nextApp.use(pinia)
    nextApp.use(VueQueryPlugin, { queryClient: cache })
    nextApp.mount(document.createElement('div'))
    extraApps.push(nextApp)
    if (!nextActions) throw new Error('Expected mounted route')
    expect(nextActions.uncertain.value?.order.order_id).toBe(105)
    expect(await nextActions.execute(orderFixture(), { status: 'COOKING' })).toBe(false)
    finishRead(cooking())
    await pending
    expect(nextActions.uncertain.value).toBeNull()
    expect(nextActions.blocked.value).toBe(false)
    expect(changeOrderStatus).toHaveBeenCalledOnce()
    expect(getOrder).toHaveBeenCalledOnce()
  })
})
