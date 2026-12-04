// @vitest-environment node
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useSessionStore } from '../../modules/auth/session'
import { employeeFixture, orderFixture, tokenFixture } from './fixtures.test-support'
import { changeOrderStatus, getOrder, getOrders, getPlace, login } from './operations'

const jsonResponse = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
const refusal = (status: number, code: string) =>
  jsonResponse(
    {
      timestamp: new Date().toISOString(),
      status,
      error: 'Error',
      code,
      message: 'Server message',
      path: '/api/v1/kitchen/orders/105/status',
    },
    status,
  )

beforeEach(() => {
  const saved = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    getItem: (key: string) => saved.get(key) ?? null,
    setItem: (key: string, value: string) => {
      saved.set(key, value)
    },
    removeItem: (key: string) => {
      saved.delete(key)
    },
    clear: () => saved.clear(),
  })
  setActivePinia(createPinia())
  sessionStorage.clear()
  useSessionStore().establish(tokenFixture())
  useSessionStore().profile = employeeFixture()
  useSessionStore().profileCheckedAt = Date.now()
})

afterEach(() => {
  vi.useRealTimers()
  useSessionStore().logout()
  vi.unstubAllGlobals()
})

describe('API authentication and isolation', () => {
  it('sends Bearer for private reads and no Bearer for public place reads or login', async () => {
    const requests: Request[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        requests.push(request)
        if (request.url.endsWith('/auth/login')) return jsonResponse(tokenFixture())
        if (request.url.endsWith('/places/1'))
          return jsonResponse({
            id: 1,
            photo: null,
            coordinates: null,
            name: 'Точка',
            address: 'Уфа',
            status: 'OPEN',
            opening_time: '10:00',
            closing_time: '22:00',
          })
        return jsonResponse(orderFixture())
      }),
    )
    await getOrder(105)
    await getPlace(1)
    await login({ username: 'cook', password: '  secret  ' })
    expect(requests[0]?.headers.get('Authorization')).toMatch(/^Bearer /)
    expect(requests[1]?.headers.has('Authorization')).toBe(false)
    expect(requests[2]?.headers.has('Authorization')).toBe(false)
    expect(await requests[2]?.json()).toEqual({ username: 'cook', password: '  secret  ' })
    expect(requests[0]?.url).toMatch(/\/api\/v1\/kitchen\/orders\/105$/)
  })

  it('refreshes and retries a private GET once on 401', async () => {
    const fresh = tokenFixture({ jti: 'fresh-jti' })
    const calls: string[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        calls.push(new URL(request.url).pathname)
        if (request.url.endsWith('/auth/refresh')) {
          expect(request.headers.get('X-Auth-Request')).toBe('1')
          return jsonResponse(fresh)
        }
        if (request.headers.get('Authorization') !== `Bearer ${fresh.access_token}`) {
          return refusal(401, 'AUTHENTICATION_FAILED')
        }
        return jsonResponse(orderFixture())
      }),
    )
    const order = await getOrder(105)
    expect(order.order_id).toBe(105)
    expect(calls).toEqual([
      '/api/v1/kitchen/orders/105',
      '/api/v1/business/auth/refresh',
      '/api/v1/kitchen/orders/105',
    ])
    expect(useSessionStore().token).toBe(fresh.access_token)
  })

  it('never replays a mutation after 401 and refreshes instead', async () => {
    const fresh = tokenFixture({ jti: 'fresh-jti' })
    const calls: string[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        calls.push(new URL(request.url).pathname)
        if (request.url.endsWith('/auth/refresh')) return jsonResponse(fresh)
        return refusal(401, 'AUTHENTICATION_FAILED')
      }),
    )
    await expect(changeOrderStatus(orderFixture(), { status: 'COOKING' })).rejects.toMatchObject({
      kind: 'validation',
      status: 401,
      outcomeUnknown: false,
    })
    expect(calls).toEqual(['/api/v1/kitchen/orders/105/status', '/api/v1/business/auth/refresh'])
    expect(useSessionStore().token).toBe(fresh.access_token)
  })

  it('invalidates current private 401 when refresh fails, including non-JSON responses', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response('Unauthorized', { status: 401 })),
    )
    await expect(getOrder(105)).rejects.toMatchObject({ status: 401 })
    expect(useSessionStore().isAuthenticated).toBe(false)
  })

  it('keeps login 401 as a form error without clearing the current session', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => refusal(401, 'AUTHENTICATION_FAILED')),
    )
    await expect(login({ username: 'cook', password: 'bad' })).rejects.toMatchObject({
      status: 401,
      outcomeUnknown: false,
    })
    expect(useSessionStore().isAuthenticated).toBe(true)
  })

  it('waits for an in-flight logout before sending a new login request', async () => {
    let resolveLogout: () => void = () => undefined
    const events: string[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        if (request.url.endsWith('/auth/logout')) {
          events.push('logout:start')
          await new Promise<void>((resolve) => {
            resolveLogout = () => {
              events.push('logout:end')
              resolve()
            }
          })
          return new Response(null, { status: 204 })
        }
        events.push('login')
        return jsonResponse(tokenFixture())
      }),
    )

    const signOutPromise = useSessionStore().signOut()
    await vi.waitFor(() => expect(events).toEqual(['logout:start']))
    const loginPromise = login({ username: 'cook', password: 'secret' })
    expect(events).toEqual(['logout:start'])
    resolveLogout()
    await signOutPromise
    await loginPromise
    expect(events).toEqual(['logout:start', 'logout:end', 'login'])
  })

  it.each([200, 401])('ignores a late response (%i) from a previous employee', async (status) => {
    let resolveResponse: (response: Response) => void = () => undefined
    const fetchMock = vi.fn(
      () =>
        new Promise<Response>((resolve) => {
          resolveResponse = resolve
        }),
    )
    vi.stubGlobal('fetch', fetchMock)
    const pending = getOrder(105)
    const result = pending.catch((error: unknown) => error)
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledOnce())
    useSessionStore().logout()
    useSessionStore().establish(tokenFixture({ employee_id: 2, sub: 'manager', role: 'MANAGER' }))
    resolveResponse(
      status === 200 ? jsonResponse(orderFixture()) : refusal(401, 'AUTHENTICATION_FAILED'),
    )
    expect(await result).toMatchObject({ kind: 'session-changed' })
    expect(useSessionStore().employee?.employee_id).toBe(2)
    expect(useSessionStore().isAuthenticated).toBe(true)
  })

  it('rejects unsafe ids and cross-place responses', async () => {
    const fetchMock = vi.fn(async () => jsonResponse(orderFixture({ place_id: 2 })))
    vi.stubGlobal('fetch', fetchMock)
    await expect(getOrder(Number.MAX_SAFE_INTEGER + 1)).rejects.toMatchObject({
      kind: 'validation',
    })
    expect(fetchMock).not.toHaveBeenCalled()
    await expect(getOrder(105)).rejects.toMatchObject({ kind: 'invalid-response' })
    await expect(getOrders(2)).rejects.toMatchObject({ status: 403 })
  })
})

describe('uncertain command results', () => {
  it.each(['network', 'server', 'html', 'schema', 'wrong-status'])(
    'does not repeat a command after %s failure',
    async (failure) => {
      const fetchMock = vi.fn(async () => {
        if (failure === 'network') throw new TypeError('Failed to fetch')
        if (failure === 'server') return refusal(502, 'INTERNAL_ERROR')
        if (failure === 'html') return new Response('<html>Proxy</html>', { status: 200 })
        if (failure === 'schema') return jsonResponse({ status: 'COOKING' })
        return jsonResponse(orderFixture())
      })
      vi.stubGlobal('fetch', fetchMock)
      await expect(changeOrderStatus(orderFixture(), { status: 'COOKING' })).rejects.toMatchObject({
        outcomeUnknown: true,
      })
      expect(fetchMock).toHaveBeenCalledOnce()
    },
  )

  it('recognizes a documented conflict as a refusal', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => refusal(409, 'ORDER_STATUS_TRANSITION_NOT_ALLOWED')),
    )
    await expect(changeOrderStatus(orderFixture(), { status: 'COOKING' })).rejects.toMatchObject({
      status: 409,
      code: 'ORDER_STATUS_TRANSITION_NOT_ALLOWED',
      outcomeUnknown: false,
    })
  })

  it('passes abort to the real transport and marks timeout as uncertain', async () => {
    vi.useFakeTimers()
    let receivedSignal: AbortSignal | undefined
    vi.stubGlobal(
      'fetch',
      vi.fn((request: Request) => {
        receivedSignal = request.signal
        return new Promise<Response>((_resolve, reject) => {
          request.signal.addEventListener('abort', () =>
            reject(new DOMException('Aborted', 'AbortError')),
          )
        })
      }),
    )
    const request = changeOrderStatus(orderFixture(), { status: 'COOKING' })
    const result = request.catch((error: unknown) => error)
    await vi.advanceTimersByTimeAsync(10001)
    expect(await result).toMatchObject({ kind: 'timeout', outcomeUnknown: true })
    expect(receivedSignal?.aborted).toBe(true)
    vi.useRealTimers()
  })

  it('accepts a confirmed stage change and sends only status', async () => {
    let sentBody: unknown
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        sentBody = await request.json()
        return jsonResponse(
          orderFixture({ status: 'COOKING', cooking_started_at: '2026-11-11T10:01:00Z' }),
        )
      }),
    )
    const order = await changeOrderStatus(orderFixture(), { status: 'COOKING' })
    expect(order.status).toBe('COOKING')
    expect(sentBody).toEqual({ status: 'COOKING' })
  })
})
