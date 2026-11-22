import { QueryClient } from '@tanstack/vue-query'
import { afterEach, describe, expect, it } from 'vitest'
import { ApiError } from '../shared/api/errors'
import { createPollingInterval } from './query'

const clients: QueryClient[] = []
afterEach(() => clients.splice(0).forEach((client) => client.clear()))

function polling() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: Infinity } },
  })
  clients.push(client)
  const interval = createPollingInterval(5000)
  // Query observers evaluate refetchInterval on intermediate states too,
  // including the pending state that clears error before an initial read.
  client.getQueryCache().subscribe((event) => interval(event.query))
  const current = () => client.getQueryCache().find({ queryKey: ['poll'] })!
  const read = async (queryFn: () => Promise<number>) => {
    await client.fetchQuery({ queryKey: ['poll'], queryFn }).catch(() => undefined)
    return interval(current())
  }
  return { client, interval, current, read }
}

describe('polling backoff', () => {
  it('backs off across separate failed reads without cached data', async () => {
    const probe = polling()
    const fail = () => Promise.reject(new ApiError('Unavailable', { kind: 'network' }))
    for (const expected of [10000, 20000, 30000, 30000]) {
      expect(await probe.read(fail)).toBe(expected)
      expect(probe.current().state.fetchFailureCount).toBe(1)
      expect(probe.interval(probe.current())).toBe(expected)
    }
  })

  it('resets consecutive failures after a successful read', async () => {
    const probe = polling()
    const fail = () => Promise.reject(new ApiError('Unavailable', { kind: 'network' }))
    await probe.read(fail)
    expect(await probe.read(fail)).toBe(20000)
    expect(await probe.read(() => Promise.resolve(1))).toBe(5000)
    expect(await probe.read(fail)).toBe(10000)
  })

  it('stops on denied access and starts fresh for a different query', async () => {
    const probe = polling()
    expect(
      await probe.read(() =>
        Promise.reject(new ApiError('Forbidden', { status: 403, kind: 'http' })),
      ),
    ).toBe(false)
    probe.client.setQueryData(['another-place'], 1)
    expect(
      probe.interval(probe.client.getQueryCache().find({ queryKey: ['another-place'] })!),
    ).toBe(5000)
  })
})
