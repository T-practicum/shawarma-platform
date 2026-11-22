import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { employeeFixture, tokenFixture } from '../../shared/api/fixtures.test-support'
import { decodeEmployeeToken, sessionStorageKey, useSessionStore } from './session'

beforeEach(() => {
  setActivePinia(createPinia())
  sessionStorage.clear()
})

afterEach(() => {
  useSessionStore().logout()
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('employee session', () => {
  it('decodes Cyrillic display claims and restores a valid session', () => {
    const response = tokenFixture()
    sessionStorage.setItem(sessionStorageKey, response.access_token)
    const session = useSessionStore()
    session.restore()
    expect(session.employee?.full_name).toBe('Иван Иванов')
    expect(session.isAuthenticated).toBe(true)
    expect(session.initialized).toBe(true)
  })

  it('rejects expired, unsafe and demo claims in real mode', () => {
    expect(() => decodeEmployeeToken(tokenFixture({ exp: 1 }).access_token)).toThrow()
    expect(() =>
      decodeEmployeeToken(tokenFixture({ place_id: Number.MAX_SAFE_INTEGER + 1 }).access_token),
    ).toThrow()
    expect(() => decodeEmployeeToken(tokenFixture({ demo: true }).access_token)).toThrow()
  })

  it('expires locally, clears persisted token and changes generation', () => {
    vi.useFakeTimers()
    const session = useSessionStore()
    session.establish(tokenFixture({ exp: Math.floor(Date.now() / 1000) + 2 }))
    const generation = session.generation
    vi.advanceTimersByTime(2100)
    expect(session.isAuthenticated).toBe(false)
    expect(session.logoutReason).toBe('expired')
    expect(session.generation).toBeGreaterThan(generation)
    expect(sessionStorage.getItem(sessionStorageKey)).toBeNull()
  })

  it('discards broken persisted sessions instead of blocking the router', () => {
    sessionStorage.setItem(sessionStorageKey, 'broken')
    const session = useSessionStore()
    session.restore()
    expect(session.initialized).toBe(true)
    expect(session.isAuthenticated).toBe(false)
    expect(sessionStorage.getItem(sessionStorageKey)).toBeNull()
  })

  it('checks current profile without changing immutable claims or restarting the session', async () => {
    const session = useSessionStore()
    session.establish(tokenFixture({ role: 'MANAGER' }))
    const generation = session.generation
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        Response.json(employeeFixture({ full_name: 'Новое имя', role: 'MANAGER' })),
      ),
    )
    await session.refreshProfile()
    expect(session.profile?.full_name).toBe('Новое имя')
    expect(session.employee?.full_name).toBe('Иван Иванов')
    expect(session.generation).toBe(generation)
    expect(session.canManage).toBe(true)
    const access = session.accessGeneration
    await session.refreshProfile()
    expect(session.accessGeneration).toBe(access)
  })

  it('uses the intersection of old token and current role in both directions', async () => {
    const session = useSessionStore()
    session.establish(tokenFixture())
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => Response.json(employeeFixture({ role: 'MANAGER' }))),
    )
    await session.refreshProfile()
    expect(session.roleChanged).toBe(true)
    expect(session.canManage).toBe(false)
    session.establish(tokenFixture({ role: 'MANAGER' }))
    await session.refreshProfile()
    const access = session.accessGeneration
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => Response.json(employeeFixture())),
    )
    await session.refreshProfile()
    expect(session.canManage).toBe(false)
    expect(session.accessGeneration).toBeGreaterThan(access)
  })

  it('deduplicates profile reads and requires recovery after a failed read', async () => {
    const session = useSessionStore()
    session.establish(tokenFixture())
    const fetchMock = vi.fn(async () => Response.json(employeeFixture()))
    vi.stubGlobal('fetch', fetchMock)
    await Promise.all([session.refreshProfile(), session.ensureProfile()])
    expect(fetchMock).toHaveBeenCalledOnce()
    await session.ensureProfile()
    expect(fetchMock).toHaveBeenCalledOnce()
    fetchMock.mockRejectedValueOnce(new TypeError('offline'))
    await expect(session.refreshProfile()).rejects.toMatchObject({ kind: 'network' })
    expect(session.isAuthenticated).toBe(true)
    expect(session.profile?.id).toBe(1)
    await session.ensureProfile()
    expect(fetchMock).toHaveBeenCalledTimes(3)
    expect(session.profileError).toBeNull()
    session.profileCheckedAt = Date.now() - 60_001
    await session.ensureProfile()
    expect(fetchMock).toHaveBeenCalledTimes(4)
  })

  it.each([{ id: 2 }, { place_id: 2 }, { username: 'another' }, { is_active: false }])(
    'ends a session whose current profile no longer matches it: %j',
    async (override) => {
      const session = useSessionStore()
      session.establish(tokenFixture())
      vi.stubGlobal(
        'fetch',
        vi.fn(async () => Response.json(employeeFixture(override))),
      )
      await expect(session.refreshProfile()).rejects.toMatchObject({ kind: 'session-changed' })
      expect(session.isAuthenticated).toBe(false)
      expect(session.profile).toBeNull()
    },
  )

  it('does not restore manager access merely because /me succeeds after a refusal', async () => {
    const session = useSessionStore()
    session.establish(tokenFixture({ role: 'MANAGER' }))
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => Response.json(employeeFixture({ role: 'MANAGER' }))),
    )
    await session.refreshProfile()
    session.denyManagement()
    await session.refreshProfile()
    expect(session.canManage).toBe(false)
    expect(session.managementDenied).toBe(true)
  })

  it('ignores a previous session profile that arrives after signing in again', async () => {
    const session = useSessionStore()
    session.establish(tokenFixture())
    let finish: (response: Response) => void = () => undefined
    const fetchMock = vi.fn(
      () =>
        new Promise<Response>((resolve) => {
          finish = resolve
        }),
    )
    vi.stubGlobal('fetch', fetchMock)
    const result = session.refreshProfile().catch((error: unknown) => error)
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledOnce())
    session.logout()
    session.establish(tokenFixture({ employee_id: 2, sub: 'manager', role: 'MANAGER' }))
    finish(Response.json(employeeFixture()))
    expect(await result).toMatchObject({ kind: 'session-changed' })
    expect(session.profile).toBeNull()
    expect(session.employee?.employee_id).toBe(2)
    expect(session.isAuthenticated).toBe(true)
  })
})
