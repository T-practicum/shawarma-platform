import { ApiError } from '../api/errors'
import {
  cancellationReasonSchema,
  type CancellationReason,
  type KitchenOrder,
  type OrderStatus,
  type OrderStatusCommand,
} from '../api/models'

export const orderStatusLabels: Record<OrderStatus, string> = {
  CREATED: 'Создан',
  ACCEPTED: 'Новый',
  COOKING: 'Готовится',
  READY: 'К выдаче',
  COMPLETED: 'Выдан',
  CANCELLED: 'Отменён',
}

export const cancellationReasonLabels: Record<CancellationReason, string> = {
  OUT_OF_STOCK: 'Закончились продукты',
  KITCHEN_OVERLOADED: 'Кухня перегружена',
  TECHNICAL_FAILURE: 'Техническая проблема',
  CLIENT_CANCELLED: 'Клиент попросил отменить',
  CLIENT_NO_SHOW: 'Клиент не пришёл',
}

export function isActiveOrder(order: Pick<KitchenOrder, 'status'>): boolean {
  return ['ACCEPTED', 'COOKING', 'READY'].includes(order.status)
}

export function nextOrderStatus(
  order: Pick<KitchenOrder, 'status'>,
): 'COOKING' | 'READY' | 'COMPLETED' | null {
  if (order.status === 'ACCEPTED') return 'COOKING'
  if (order.status === 'COOKING') return 'READY'
  if (order.status === 'READY') return 'COMPLETED'
  return null
}

export function availableCancellationReasons(
  order: Pick<KitchenOrder, 'status' | 'ready_at'>,
): CancellationReason[] {
  if (!isActiveOrder(order)) return []
  const reasons: CancellationReason[] = ['OUT_OF_STOCK', 'KITCHEN_OVERLOADED', 'TECHNICAL_FAILURE']
  if (order.status === 'ACCEPTED') reasons.push('CLIENT_CANCELLED')
  // Server time is authoritative. A slow device clock must not permanently
  // prevent staff from requesting no-show cancellation after the 30-minute rule.
  if (order.status === 'READY' && order.ready_at) reasons.push('CLIENT_NO_SHOW')
  return reasons
}

export function buildOrderStatusBody(
  order: KitchenOrder,
  command: OrderStatusCommand,
): OrderStatusCommand {
  const invalid = (message: string): never => {
    throw new ApiError(message, { kind: 'validation' })
  }
  if (!command || typeof command !== 'object') return invalid('Выберите действие для заказа.')
  if (!isActiveOrder(order)) return invalid('Этот заказ уже завершён. Обновите его состояние.')
  if (command.status !== 'CANCELLED') {
    if ('cancellation_reason' in command || 'cancellation_comment' in command)
      return invalid('Причина и комментарий нужны только при отмене заказа.')
    if (command.status !== nextOrderStatus(order))
      return invalid('Нельзя пропускать этапы приготовления.')
    return { status: command.status }
  }
  const reason = cancellationReasonSchema.safeParse(command.cancellation_reason)
  if (!reason.success || !availableCancellationReasons(order).includes(reason.data))
    return invalid('Выберите доступную причину отмены.')
  if (
    command.cancellation_comment !== undefined &&
    command.cancellation_comment !== null &&
    (typeof command.cancellation_comment !== 'string' ||
      Array.from(command.cancellation_comment).length > 500)
  )
    return invalid('Комментарий должен быть не длиннее 500 символов.')
  return {
    status: 'CANCELLED',
    cancellation_reason: reason.data,
    ...(command.cancellation_comment === undefined
      ? {}
      : { cancellation_comment: command.cancellation_comment }),
  }
}
