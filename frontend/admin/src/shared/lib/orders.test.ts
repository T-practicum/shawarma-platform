import { describe, expect, it } from 'vitest'
import { orderFixture } from '../api/fixtures.test-support'
import type { OrderStatusCommand } from '../api/models'
import { kitchenOrderSchema, queueSchema } from '../api/models'
import { availableCancellationReasons, buildOrderStatusBody, nextOrderStatus } from './orders'
import { formatMoney, formatTime } from './format'

describe('order commands', () => {
  it('allows only the next stage and sends no cancellation fields', () => {
    expect(buildOrderStatusBody(orderFixture(), { status: 'COOKING' })).toEqual({
      status: 'COOKING',
    })
    expect(() => buildOrderStatusBody(orderFixture(), { status: 'READY' })).toThrow()
    expect(nextOrderStatus(orderFixture({ status: 'COMPLETED' }))).toBeNull()
  })

  it('rejects even null cancellation fields on normal transitions', () => {
    const command = {
      status: 'COOKING',
      cancellation_comment: null,
    } as unknown as OrderStatusCommand
    expect(() => buildOrderStatusBody(orderFixture(), command)).toThrow()
  })

  it('requires a cancellation reason and preserves comment whitespace', () => {
    expect(() =>
      buildOrderStatusBody(orderFixture(), { status: 'CANCELLED' } as OrderStatusCommand),
    ).toThrow()
    const command = {
      status: 'CANCELLED',
      cancellation_reason: 'CLIENT_CANCELLED',
      cancellation_comment: '  просьба  ',
    } as const
    expect(buildOrderStatusBody(orderFixture(), command)).toEqual(command)
    expect(() => buildOrderStatusBody(orderFixture({ status: 'COOKING' }), command)).toThrow()
  })

  it('counts comments in Unicode code points, without truncating emoji', () => {
    const command = {
      status: 'CANCELLED',
      cancellation_reason: 'OUT_OF_STOCK',
      cancellation_comment: '🥙'.repeat(500),
    } as const
    expect(buildOrderStatusBody(orderFixture(), command)).toEqual(command)
    expect(() =>
      buildOrderStatusBody(orderFixture(), { ...command, cancellation_comment: '🥙'.repeat(501) }),
    ).toThrow()
  })

  it('lets the server decide no-show timing and requires a ready timestamp', () => {
    expect(
      availableCancellationReasons(
        orderFixture({ status: 'READY', ready_at: new Date(Date.now() + 60000).toISOString() }),
      ),
    ).toContain('CLIENT_NO_SHOW')
    expect(availableCancellationReasons(orderFixture({ status: 'READY' }))).not.toContain(
      'CLIENT_NO_SHOW',
    )
    expect(availableCancellationReasons(orderFixture({ status: 'COMPLETED' }))).toEqual([])
  })
})

describe('runtime order validation', () => {
  it('accepts null modifiers and menu references', () => {
    expect(kitchenOrderSchema.safeParse(orderFixture()).success).toBe(true)
  })

  it('keeps orders covered by a full discount in the active queue', () => {
    const freeOrder = orderFixture({ order_id: 106, total_amount: 0 })
    expect(queueSchema.parse([orderFixture(), freeOrder])[1]?.total_amount).toBe(0)
    expect(kitchenOrderSchema.safeParse(orderFixture({ total_amount: -1 })).success).toBe(false)
  })

  it('rejects unknown statuses, unsafe ids, duplicate orders and incomplete stage data', () => {
    expect(kitchenOrderSchema.safeParse({ ...orderFixture(), status: 'SURPRISE' }).success).toBe(
      false,
    )
    expect(
      kitchenOrderSchema.safeParse(orderFixture({ order_id: Number.MAX_SAFE_INTEGER + 1 })).success,
    ).toBe(false)
    expect(kitchenOrderSchema.safeParse(orderFixture({ status: 'READY' })).success).toBe(false)
    expect(queueSchema.safeParse([orderFixture(), orderFixture()]).success).toBe(false)
  })
})

describe('formatting', () => {
  it('keeps whole amounts clean and fractional amounts precise', () => {
    expect(formatMoney(1250).replace(/\s/g, ' ')).toBe('1 250 ₽')
    expect(formatMoney(149.5).replace(/\s/g, ' ')).toBe('149,50 ₽')
  })

  it('shows order timestamps in Ufa regardless of device timezone', () => {
    expect(formatTime('2026-11-11T10:20:00Z')).toBe('15:20')
  })
})
