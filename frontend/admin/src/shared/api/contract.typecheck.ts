import type { Client } from 'openapi-fetch'
import type { paths as BusinessPaths } from './generated/business'
import type { paths as ClientPaths } from './generated/client'

type StaffPaths = BusinessPaths & Pick<ClientPaths, '/business/places/{placeId}'>

// Compile-only integration probe: this function is never imported by the app.
// Keep calls for operations not yet used by the first kitchen slice.
export async function typecheckFutureOperations(client: Client<StaffPaths>) {
  await client.GET('/business/auth/me')
  await client.POST('/business/auth/refresh', {
    params: { header: { 'X-Auth-Request': '1' } },
  })
  await client.POST('/business/auth/logout', {
    params: { header: { 'X-Auth-Request': '1' } },
  })
  await client.GET('/business/places/{placeId}/status', { params: { path: { placeId: 1 } } })
  await client.PATCH('/business/places/{placeId}/schedule', {
    params: { path: { placeId: 1 } },
    body: { opening_time: '10:30' },
  })
  await client.PATCH('/business/places/{placeId}/coordinates', {
    params: { path: { placeId: 1 } },
    body: {
      coordinates: { latitude: 54.735147, longitude: 55.958727 },
      expected_coordinates: null,
    },
  })
  await client.GET('/business/places/{placeId}/employees', { params: { path: { placeId: 1 } } })
  await client.POST('/business/places/{placeId}/employees', {
    params: { path: { placeId: 1 } },
    body: { username: 'new_cook', password: 'example', full_name: 'Иван Иванов', role: 'COOK' },
  })
  await client.PATCH('/business/places/{placeId}/employees/{employeeId}', {
    params: { path: { placeId: 1, employeeId: 2 } },
    body: { is_active: false },
  })
  await client.POST('/business/places/{placeId}/pause', {
    params: { path: { placeId: 1 } },
    body: {},
  })
  await client.GET('/business/places/{placeId}/stop-list', { params: { path: { placeId: 1 } } })
  await client.POST('/business/places/{placeId}/stop-list', {
    params: { path: { placeId: 1 } },
    body: {
      items: [
        { id: 12, type: 'MENU_ITEM', is_available: false },
        { id: 12, type: 'MODIFIER', is_available: true },
      ],
    },
  })

  await client.POST('/business/places/{placeId}/menu/{itemId}/modifiers', {
    params: { path: { placeId: 1, itemId: 12 } },
    body: { name: 'Халапеньо', type: 'ADDON', price: 30 },
  })

  const deleted = await client.DELETE(
    '/business/places/{placeId}/menu/{itemId}/modifiers/{modifierId}',
    { params: { path: { placeId: 1, itemId: 12, modifierId: 102 } } },
  )
  const emptyResponse: undefined = deleted.data
  return emptyResponse
}
