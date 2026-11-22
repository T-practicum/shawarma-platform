import { ApiError } from '../../shared/api/errors'
import { environment } from '../../shared/lib/storage'
/** ifAvailable deliberately rejects repeated commands instead of queueing them. */
export async function withCustomerLock<T>(userId: number, work: () => Promise<T>): Promise<T> {
  if (typeof navigator === 'undefined' || !navigator.locks) throw new ApiError('Обновите браузер, чтобы безопасно изменять и оформлять заказ', { kind: 'local' })
  return navigator.locks.request(`shawarma-client:${environment}:${userId}:commands`, { ifAvailable: true }, async (lock) => {
    if (!lock) throw new ApiError('Другое действие с корзиной ещё выполняется', { kind: 'local' })
    return work()
  })
}
