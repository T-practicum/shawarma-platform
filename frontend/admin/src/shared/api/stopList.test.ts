// @vitest-environment node
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useSessionStore } from '../../modules/auth/session'
import { errorMessage } from './errors'
import { employeeFixture, tokenFixture } from './fixtures.test-support'
import type { MenuItem, StopListItem, StopListResponse } from './models'
import { getStopList, updateStopList } from './operations'

const path = '/api/v1/business/places/1/stop-list'
const dish: MenuItem = {
  id: 8,
  place_id: 1,
  name: 'Шаурма',
  category: 'SHAWARMA',
  photo: null,
  base_price: 300,
  cooking_time: 5,
  is_archived: false,
  is_available: true,
  modifiers: [{ id: 8, type: 'ADDON', name: 'Сыр', price: 30, is_available: false }],
}
const stopDish: StopListItem = { type: 'MENU_ITEM', id: 8, is_available: false }
const enableCheese: StopListItem = { type: 'MODIFIER', id: 8, is_available: true }
const result: StopListResponse = {
  place_id: 1,
  updated_at: '2026-11-11T10:00:00Z',
  items: [enableCheese, stopDish],
}

function signIn(role: 'COOK' | 'MANAGER') {
  const session = useSessionStore()
  session.establish(tokenFixture({ role }))
  session.profile = employeeFixture({ role })
  session.profileCheckedAt = Date.now()
}

beforeEach(() => {
  setActivePinia(createPinia())
  signIn('COOK')
})

afterEach(() => {
  useSessionStore().logout('expired')
  vi.unstubAllGlobals()
})

describe('stop-list API', () => {
  it.each(['COOK', 'MANAGER'] as const)(
    'lets %s read and change independent flags with the same numeric ID',
    async (role) => {
      signIn(role)
      const fetchMock = vi.fn(async (request: Request) => {
        expect(new URL(request.url).pathname).toBe(path)
        expect(request.headers.get('authorization')).toBe(`Bearer ${useSessionStore().token}`)
        if (request.method === 'GET') return Response.json([dish])
        expect(request.method).toBe('POST')
        expect(await request.json()).toEqual({ items: [stopDish, enableCheese] })
        return Response.json(result)
      })
      vi.stubGlobal('fetch', fetchMock)
      expect(await getStopList(1)).toEqual([dish])
      expect(await updateStopList(1, [stopDish, enableCheese])).toEqual(result)
      expect(fetchMock).toHaveBeenCalledTimes(2)
    },
  )

  it('accepts an empty kitchen menu', async () => {
    vi.stubGlobal('fetch', async () => Response.json([]))
    expect(await getStopList(1)).toEqual([])
  })

  it('rejects foreign, archived and ambiguous menu entries', async () => {
    for (const menu of [
      [{ ...dish, place_id: 2 }],
      [{ ...dish, is_archived: true }],
      [dish, { ...dish, modifiers: [] }],
      [dish, { ...dish, id: 9 }],
    ]) {
      vi.stubGlobal('fetch', async () => Response.json(menu))
      await expect(getStopList(1)).rejects.toMatchObject({
        kind: 'invalid-response',
        outcomeUnknown: false,
      })
    }
  })

  it('blocks another place and invalid batches before dispatch', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)
    await expect(getStopList(2)).rejects.toMatchObject({ status: 403 })
    await expect(updateStopList(2, [stopDish])).rejects.toMatchObject({ status: 403 })
    for (const items of [
      [],
      [stopDish, { ...stopDish, is_available: true }],
      [{ ...stopDish, id: 0 }],
      [{ ...stopDish, id: Number.MAX_SAFE_INTEGER + 1 }],
      [{ ...stopDish, type: 'ADDON' }],
      [{ ...stopDish, is_available: 'false' }],
      [{ ...stopDish, is_archived: true }],
    ]) {
      await expect(updateStopList(1, items as StopListItem[])).rejects.toMatchObject({
        kind: 'validation',
        outcomeUnknown: false,
      })
    }
    expect(fetchMock).not.toHaveBeenCalled()
  })

  it('requires confirmation of the correct place and every requested flag exactly once', async () => {
    for (const response of [
      { ...result, place_id: 2 },
      { ...result, updated_at: null },
      { ...result, items: [stopDish] },
      { ...result, items: [stopDish, stopDish] },
      { ...result, items: [stopDish, { ...enableCheese, id: 9 }] },
      { ...result, items: [stopDish, { ...enableCheese, is_available: false }] },
    ]) {
      vi.stubGlobal('fetch', async () => Response.json(response))
      await expect(updateStopList(1, [stopDish, enableCheese])).rejects.toMatchObject({
        kind: 'invalid-response',
        outcomeUnknown: true,
      })
    }
  })

  it('treats a documented 404 as a refusal of the entire command', async () => {
    vi.stubGlobal('fetch', async () =>
      Response.json(
        {
          timestamp: result.updated_at,
          status: 404,
          error: 'Not Found',
          code: 'RESOURCE_NOT_FOUND',
          message: 'Not found',
          path,
        },
        { status: 404 },
      ),
    )
    const error = await updateStopList(1, [stopDish, enableCheese]).catch((cause) => cause)
    expect(error).toMatchObject({ status: 404, outcomeUnknown: false })
    expect(errorMessage(error, 'stop-list')).toContain('Обновите стоп-лист')
  })

  it('does not retry a command after losing its response', async () => {
    const fetchMock = vi.fn().mockRejectedValue(new TypeError('Network error'))
    vi.stubGlobal('fetch', fetchMock)
    const error = await updateStopList(1, [stopDish]).catch((cause) => cause)
    expect(error).toMatchObject({ kind: 'network', outcomeUnknown: true })
    expect(errorMessage(error, 'stop-list')).toContain('Проверим стоп-лист')
    expect(fetchMock).toHaveBeenCalledOnce()
  })
})
