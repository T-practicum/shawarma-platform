import { describe, expect, it } from 'vitest'
import { destination, maxChatUrl } from '@/modules/miniapp/launch'

describe('MAX chat link', () => {
  it('uses only a public bot name on the MAX domain', () => {
    expect(maxChatUrl(' @id123_2_bot ')).toBe('https://max.ru/id123_2_bot')
    expect(maxChatUrl('test_bot')).toBe('https://max.ru/test_bot')
  })

  it.each([undefined, '', '@', 'https://other.example', 'user?startapp=order_2', '../bot', 'bot/other'])(
    'hides the link for invalid configuration %s', value => {
      expect(maxChatUrl(value)).toBe('')
    },
  )
})

describe('mini-app launch routes', () => {
  it.each([
    ['menu', '/'], ['orders', '/orders'], ['place_42', '/places/42'], ['order_88', '/orders/88'],
    ['link_' + 'a'.repeat(43), '/connect'], ['link_short', '/'], ['order_0', '/'],
    ['order_9007199254740992', '/'], ['//example.com', '/'],
  ])('maps %s only to a known route', (payload, path) => {
    expect(destination(payload)).toBe(path)
  })
})
