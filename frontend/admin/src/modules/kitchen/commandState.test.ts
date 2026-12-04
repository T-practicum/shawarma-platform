import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import { orderFixture, tokenFixture } from '../../shared/api/fixtures.test-support'
import { useSessionStore } from '../auth/session'
import { pendingCommandStorageKey, useKitchenCommandState } from './commandState'

let instances: Pinia[]
function activateNewApp() {
  const pinia = createPinia()
  instances.push(pinia)
  setActivePinia(pinia)
  return pinia
}

beforeEach(() => {
  instances = []
  sessionStorage.clear()
  activateNewApp()
  useSessionStore().establish(tokenFixture())
})

afterEach(() => {
  for (const pinia of instances) disposePinia(pinia)
  sessionStorage.clear()
})

describe('pending kitchen command state', () => {
  it('restores an unresolved command after reload even when access token rotated', async () => {
    const state = useKitchenCommandState()
    state.remember(orderFixture(), { status: 'COOKING' })
    activateNewApp()
    useSessionStore().establish(tokenFixture({ jti: 'rotated-jti' }))
    const restored = useKitchenCommandState()
    expect(restored.uncertain?.order.order_id).toBe(105)
    expect(restored.uncertain?.command).toEqual({ status: 'COOKING' })
    expect(restored.busyId).toBeNull()
    expect(restored.verificationCount).toBe(0)
  })

  it('does not restore pending work for a different employee', () => {
    useKitchenCommandState().remember(orderFixture(), { status: 'COOKING' })
    activateNewApp()
    useSessionStore().establish(tokenFixture({ employee_id: 2 }))
    expect(useKitchenCommandState().uncertain).toBeNull()
    expect(sessionStorage.getItem(pendingCommandStorageKey)).toBeNull()
  })

  it('validates persisted order data and command rules before recovery', () => {
    sessionStorage.setItem(
      pendingCommandStorageKey,
      JSON.stringify({
        employeeId: 1,
        placeId: 1,
        username: 'cook',
        order: orderFixture(),
        command: { status: 'READY' },
      }),
    )
    expect(useKitchenCommandState().uncertain).toBeNull()
    expect(sessionStorage.getItem(pendingCommandStorageKey)).toBeNull()
  })

  it('clears state and persistence on logout', () => {
    const state = useKitchenCommandState()
    state.remember(orderFixture(), { status: 'COOKING' })
    state.busyId = 105
    state.uncertain = { order: orderFixture(), command: { status: 'COOKING' } }
    useSessionStore().logout()
    expect(state.uncertain).toBeNull()
    expect(state.busyId).toBeNull()
    expect(sessionStorage.getItem(pendingCommandStorageKey)).toBeNull()
  })

  it('warns before leaving the document only while an action is unresolved', () => {
    const state = useKitchenCommandState()
    const idleEvent = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(idleEvent)
    expect(idleEvent.defaultPrevented).toBe(false)
    state.busyId = 105
    const busyEvent = new Event('beforeunload', { cancelable: true })
    window.dispatchEvent(busyEvent)
    expect(busyEvent.defaultPrevented).toBe(true)
  })
})
