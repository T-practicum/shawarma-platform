import createClient from 'openapi-fetch'
import type { z } from 'zod'
import { useSessionStore } from '../../modules/auth/session'
import type { paths as BusinessPaths } from './generated/business'
import type { paths as ClientPaths } from './generated/client'
import { ApiError, isDocumentedRefusal } from './errors'

type ApiPaths = BusinessPaths &
  Pick<ClientPaths, '/business/places' | '/business/places/{placeId}'>
type ApiResult = { data?: unknown; error?: unknown; response: Response }
type RequestContext = { signal: AbortSignal; headers: Record<string, string> }

const origin = typeof location === 'undefined' ? 'http://localhost' : location.origin
const configuredBase = import.meta.env.VITE_API_BASE_URL || '/api/v1'
export const apiBaseUrl = new URL(configuredBase.replace(/\/$/, ''), origin)
  .toString()
  .replace(/\/$/, '')
const configuredTimeout = Number(import.meta.env.VITE_API_TIMEOUT_MS || 10000)
const timeoutMs =
  Number.isFinite(configuredTimeout) && configuredTimeout > 0 ? configuredTimeout : 10000

const nonCommandAuthPaths = new Set([
  '/business/auth/login',
  '/business/auth/refresh',
  '/business/auth/logout',
])

export const apiClient = createClient<ApiPaths>({
  baseUrl: apiBaseUrl,
  credentials: 'same-origin',
  // Resolve fetch at request time so the dev worker and test transport can start
  // after modules load without retaining a reference to the real network.
  fetch: (request) => globalThis.fetch(request),
})

apiClient.use({
  async onResponse({ request, response, schemaPath }) {
    const command = request.method !== 'GET' && !nonCommandAuthPaths.has(schemaPath)
    if (response.status === 204) return response
    let body: unknown
    try {
      if (!response.headers.get('content-type')?.includes('application/json'))
        throw new Error('Expected JSON')
      body = await response.clone().json()
    } catch (cause) {
      throw new ApiError('The server response is not valid JSON', {
        status: response.status,
        kind: 'invalid-response',
        outcomeUnknown: command,
        cause,
      })
    }
    if (!response.ok) {
      const code =
        body && typeof body === 'object' && 'code' in body && typeof body.code === 'string'
          ? body.code
          : null
      throw new ApiError('The server rejected the request', {
        status: response.status,
        code,
        kind: 'http',
        outcomeUnknown:
          command && (response.status >= 500 || !isDocumentedRefusal(body, response.status)),
      })
    }
    return response
  },
})

/** No silent command retries: reads recover from 401 via refresh; mutations never replay. */
export async function apiRequest<T>(
  execute: (context: RequestContext) => Promise<ApiResult>,
  schema: z.ZodTypeAny,
  options: {
    signal?: AbortSignal | undefined
    public?: boolean
    mutation?: boolean
    expectedStatus?: number
    manager?: boolean
  } = {},
): Promise<T> {
  const session = useSessionStore()
  if (!options.public) {
    await session.ensureFreshToken(options.mutation ? 30_000 : 5_000)
    if (!session.ensureCurrent()) {
      throw new ApiError('Authentication required', { status: 401, kind: 'http' })
    }
  }
  // A failed profile read happens before any command is sent, so its outcome is known.
  const startingGeneration = session.generation
  const startingAccess = session.accessGeneration
  if (options.mutation && typeof navigator !== 'undefined' && navigator.onLine === false) {
    throw new ApiError('Нет связи. Обновите данные перед действием.', { kind: 'validation' })
  }
  if (!options.public && (options.mutation || options.manager)) {
    await session.ensureProfile()
    if (session.generation !== startingGeneration)
      throw new ApiError('Session changed', { kind: 'session-changed' })
    if (options.mutation && options.manager && session.accessGeneration !== startingAccess)
      throw new ApiError('Права доступа изменились. Проверьте данные перед сохранением.', {
        kind: 'access-changed',
      })
  }
  if (options.manager && !session.canManage)
    throw new ApiError('У вас нет доступа к управлению точкой.', {
      kind: 'http',
      status: 403,
      code: 'ACCESS_DENIED',
    })
  const generation = session.generation
  const accessGeneration = session.accessGeneration
  const controller = new AbortController()
  let timedOut = false
  let dispatched = false
  const abort = () => controller.abort(options.signal?.reason)
  if (options.signal?.aborted) abort()
  else options.signal?.addEventListener('abort', abort, { once: true })
  const timer = setTimeout(() => {
    timedOut = true
    controller.abort()
  }, timeoutMs)

  const sendOnce = async (bearerToken: string | null): Promise<T> => {
    const headers: Record<string, string> = {}
    if (!options.public && bearerToken) headers.Authorization = `Bearer ${bearerToken}`
    if (controller.signal.aborted) throw new DOMException('Request aborted', 'AbortError')
    dispatched = true
    const result = await execute({ signal: controller.signal, headers })
    if (session.generation !== generation)
      throw new ApiError('Session changed', { kind: 'session-changed' })
    if (options.manager && session.accessGeneration !== accessGeneration)
      throw new ApiError('Права доступа изменились.', {
        kind: 'access-changed',
        outcomeUnknown: options.mutation === true,
      })
    if (result.response.status !== (options.expectedStatus ?? 200)) {
      throw new ApiError('Unexpected response status', {
        status: result.response.status,
        kind: 'invalid-response',
        outcomeUnknown: options.mutation === true,
      })
    }
    const parsed = schema.safeParse(result.data)
    if (!parsed.success) {
      throw new ApiError('The server response does not match the API contract', {
        status: result.response.status,
        kind: 'invalid-response',
        outcomeUnknown: options.mutation === true,
        cause: parsed.error,
      })
    }
    return parsed.data as T
  }

  const handleError = (cause: unknown): never => {
    if (session.generation !== generation)
      throw new ApiError('Session changed', { kind: 'session-changed' })
    if (options.manager && session.accessGeneration !== accessGeneration)
      throw new ApiError('Права доступа изменились.', {
        kind: 'access-changed',
        outcomeUnknown: options.mutation === true,
      })
    if (cause instanceof ApiError) {
      if (!options.public && cause.status === 401) session.logout('unauthorized')
      if (options.manager && cause.status === 403) {
        session.denyManagement()
        // Check the current role once, without re-enabling a refused capability.
        void session.refreshProfile().catch(() => undefined)
      }
      throw cause
    }
    throw new ApiError('Request failed', {
      kind: timedOut ? 'timeout' : controller.signal.aborted ? 'cancelled' : 'network',
      outcomeUnknown: options.mutation === true && dispatched,
      cause,
    })
  }

  const sentToken = session.token
  try {
    return await sendOnce(sentToken)
  } catch (cause) {
    if (
      cause instanceof ApiError &&
      !options.public &&
      cause.status === 401 &&
      session.generation === generation &&
      (!options.manager || session.accessGeneration === accessGeneration)
    ) {
      let refreshed = false
      try {
        refreshed = await session.refresh({ failedToken: sentToken })
      } catch (refreshError) {
        if (refreshError instanceof ApiError && refreshError.kind === 'session-changed') {
          throw refreshError
        }
        if (
          refreshError instanceof ApiError &&
          (refreshError.status === 401 || refreshError.status === 403)
        ) {
          session.logout('unauthorized')
          throw cause
        }
        throw refreshError
      }
      if (!refreshed) {
        session.logout('unauthorized')
        throw cause
      }
      if (session.generation !== generation)
        throw new ApiError('Session changed', { kind: 'session-changed' })
      if (options.manager && session.accessGeneration !== accessGeneration)
        throw new ApiError('Права доступа изменились.', { kind: 'access-changed' })
      if (options.mutation) {
        throw new ApiError('Сессия обновлена. Проверьте данные и повторите действие.', {
          kind: 'validation',
          status: 401,
        })
      }
      try {
        return await sendOnce(session.token)
      } catch (retryCause) {
        return handleError(retryCause)
      }
    }
    return handleError(cause)
  } finally {
    clearTimeout(timer)
    options.signal?.removeEventListener('abort', abort)
  }
}
