import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { employeeFixture, tokenFixture } from '../../shared/api/fixtures.test-support'
import { decodeEmployeeToken, sessionStorageKey, useSessionStore } from './session'

let pinia: Pinia

beforeEach(() => {
  pinia = createPinia()
  setActivePinia(pinia)
  sessionStorage.clear()
})

afterEach(() => {
  vi.useRealTimers()
  useSessionStore().logout()
  disposePinia(pinia)
  vi.unstubAllGlobals()
})

describe('employee session', () => {
  it('decodes Cyrillic display claims and restores a valid session', async () => {
    const response = tokenFixture()
    sessionStorage.setItem(sessionStorageKey, response.access_token)
    const session = useSessionStore()
    await session.restore()
    expect(session.employee?.full_name).toBe('Иван Иванов')
    expect(session.isAuthenticated).toBe(true)
    expect(session.initialized).toBe(true)
  })

  it('restores session via refresh endpoint when sessionStorage is empty', async () => {
    const refreshed = tokenFixture({ full_name: 'Обновлённое Имя', jti: 'refreshed-jti' })
    const fetchMock = vi.fn(async (request: Request) => {
      expect(request.url).toMatch(/\/api\/v1\/business\/auth\/refresh$/)
      expect(request.method).toBe('POST')
      expect(request.headers.get('X-Auth-Request')).toBe('1')
      expect(request.headers.has('Authorization')).toBe(false)
      return Response.json(refreshed)
    })
    vi.stubGlobal('fetch', fetchMock)

    const session = useSessionStore()
    expect(await session.restore()).toBe(true)
    expect(session.isAuthenticated).toBe(true)
    expect(session.employee?.full_name).toBe('Обновлённое Имя')
    expect(sessionStorage.getItem(sessionStorageKey)).toBe(refreshed.access_token)
  })

  it('rejects expired, unsafe and demo claims in real mode', () => {
    expect(() => decodeEmployeeToken(tokenFixture({ exp: 1 }).access_token)).toThrow()
    expect(() =>
      decodeEmployeeToken(tokenFixture({ place_id: Number.MAX_SAFE_INTEGER + 1 }).access_token),
    ).toThrow()
    expect(() => decodeEmployeeToken(tokenFixture({ demo: true }).access_token)).toThrow()
  })

  it('proactively refreshes before expiry without resetting generation and updates claims', async () => {
    vi.useFakeTimers()
    const nowSec = Math.floor(Date.now() / 1000)
    const initial = tokenFixture({ iat: nowSec, exp: nowSec + 100, jti: 'initial-jti' })
    const rotated = tokenFixture({
      iat: nowSec + 80,
      exp: nowSec + 980,
      full_name: 'Мария Новая',
      jti: 'rotated-jti',
    })
    const fetchMock = vi.fn(async () => Response.json(rotated))
    vi.stubGlobal('fetch', fetchMock)

    const session = useSessionStore()
    session.establish(initial)
    const generation = session.generation

    await vi.advanceTimersByTimeAsync(81_000)
    vi.useRealTimers()
    await vi.waitFor(() => expect(session.token).toBe(rotated.access_token))
    expect(fetchMock).toHaveBeenCalledOnce()
    expect(session.isAuthenticated).toBe(true)
    expect(session.employee?.full_name).toBe('Мария Новая')
    expect(session.generation).toBe(generation)
  })

  it('expires locally when refresh fails with 401 and clears persisted token', async () => {
    vi.useFakeTimers()
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        Response.json(
          {
            timestamp: new Date().toISOString(),
            status: 401,
            error: 'Unauthorized',
            code: 'AUTHENTICATION_FAILED',
            message: 'Expired',
            path: '/api/v1/business/auth/refresh',
          },
          { status: 401 },
        ),
      ),
    )
    const session = useSessionStore()
    session.establish(tokenFixture({ exp: Math.floor(Date.now() / 1000) + 2 }))
    const generation = session.generation
    await vi.advanceTimersByTimeAsync(2500)
    await vi.dynamicImportSettled()
    expect(session.isAuthenticated).toBe(false)
    expect(session.logoutReason).toBe('expired')
    expect(session.generation).toBeGreaterThan(generation)
    expect(sessionStorage.getItem(sessionStorageKey)).toBeNull()
    vi.useRealTimers()
  })

  it('deduplicates concurrent refresh calls and revokes server session on signOut', async () => {
    const rotated = tokenFixture({ jti: 'single-flight' })
    const requests: Request[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        requests.push(request)
        if (request.url.endsWith('/auth/logout')) return new Response(null, { status: 204 })
        return Response.json(rotated)
      }),
    )
    const session = useSessionStore()
    session.establish(tokenFixture({ exp: Math.floor(Date.now() / 1000) + 10 }))

    await Promise.all([
      session.refresh({ minValidityMs: 60_000 }),
      session.refresh({ minValidityMs: 60_000 }),
    ])
    expect(requests.filter((request) => request.url.endsWith('/auth/refresh'))).toHaveLength(1)

    await session.signOut()
    const logoutCall = requests.find((request) => request.url.endsWith('/auth/logout'))
    expect(logoutCall?.headers.get('X-Auth-Request')).toBe('1')
    expect(logoutCall?.headers.has('Authorization')).toBe(false)
    expect(session.isAuthenticated).toBe(false)
  })

  it('discards broken persisted sessions instead of blocking the router', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        Response.json(
          {
            timestamp: new Date().toISOString(),
            status: 401,
            error: 'Unauthorized',
            code: 'AUTHENTICATION_FAILED',
            message: 'No cookie',
            path: '/api/v1/business/auth/refresh',
          },
          { status: 401 },
        ),
      ),
    )
    sessionStorage.setItem(sessionStorageKey, 'broken')
    const session = useSessionStore()
    await session.restore()
    expect(session.initialized).toBe(true)
    expect(session.isAuthenticated).toBe(false)
    expect(session.restoreError).toBeNull()
    expect(sessionStorage.getItem(sessionStorageKey)).toBeNull()
  })

  it('records restoreError on cold-start network failure without losing retry capability', async () => {
    const fetchMock = vi
      .fn()
      .mockRejectedValueOnce(new TypeError('offline'))
      .mockResolvedValueOnce(Response.json(tokenFixture({ jti: 'recovered' })))
    vi.stubGlobal('fetch', fetchMock)

    const session = useSessionStore()
    expect(await session.restore()).toBe(false)
    expect(session.initialized).toBe(true)
    expect(session.restoreError).toBeTruthy()

    expect(await session.retryRestore()).toBe(true)
    expect(session.restoreError).toBeNull()
    expect(session.isAuthenticated).toBe(true)
  })

  it('preserves expired logoutReason across retryRestore after a transient error', async () => {
    const expired = tokenFixture({
      iat: Math.floor(Date.now() / 1000) - 1200,
      exp: Math.floor(Date.now() / 1000) - 60,
    })
    sessionStorage.setItem(sessionStorageKey, expired.access_token)
    const fetchMock = vi
      .fn()
      .mockRejectedValueOnce(new TypeError('offline'))
      .mockResolvedValueOnce(Response.json({ code: 'AUTHENTICATION_FAILED' }, { status: 401 }))
    vi.stubGlobal('fetch', fetchMock)

    const session = useSessionStore()
    expect(await session.restore()).toBe(false)
    expect(session.restoreError).toBeTruthy()
    expect(await session.retryRestore()).toBe(false)
    expect(session.restoreError).toBeNull()
    expect(session.logoutReason).toBe('expired')
  })

  it('scales ensureFreshToken threshold to short token lifetimes', async () => {
    const nowSec = Math.floor(Date.now() / 1000)
    const shortToken = tokenFixture({ iat: nowSec, exp: nowSec + 20, expires_in: 20 })
    const fetchMock = vi.fn(async () => Response.json(tokenFixture({ jti: 'rotated' })))
    vi.stubGlobal('fetch', fetchMock)

    const session = useSessionStore()
    session.establish(shortToken)
    // 20s token -> 25% lead = 5s; with 20s left it must NOT refresh before every mutation.
    await session.ensureFreshToken(30_000)
    expect(fetchMock).not.toHaveBeenCalled()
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
