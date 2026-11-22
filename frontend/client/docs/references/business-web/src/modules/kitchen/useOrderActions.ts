import { computed, onMounted } from 'vue'
import { storeToRefs } from 'pinia'
import { useMutation, useQueryClient } from '@tanstack/vue-query'
import { useSessionStore } from '../auth/session'
import { changeOrderStatus, getOrder } from '../../shared/api/operations'
import { ApiError, errorMessage } from '../../shared/api/errors'
import type { KitchenOrder, OrderStatusCommand } from '../../shared/api/models'
import { isActiveOrder, orderStatusLabels } from '../../shared/lib/orders'
import { useKitchenCommandState } from './commandState'

export function useOrderActions() {
  const session = useSessionStore()
  const cache = useQueryClient()
  const state = useKitchenCommandState()
  const { message, failure, uncertain, checking, lastVerified, verificationCount, busyId } =
    storeToRefs(state)
  const scope = () => ['session', session.generation] as const
  const queueKey = () => [...scope(), 'queue', session.employee?.place_id]
  const orderKey = (id: number) => [...scope(), 'order', session.employee?.place_id, id]

  function apply(order: KitchenOrder) {
    cache.setQueryData(orderKey(order.order_id), order)
    const queue = cache.getQueryState<KitchenOrder[]>(queueKey())
    if (queue?.data) {
      // Reading one order cannot make the rest of an older queue fresh.
      cache.setQueryData<KitchenOrder[]>(
        queueKey(),
        (orders) =>
          orders?.flatMap((item) =>
            item.order_id === order.order_id ? (isActiveOrder(order) ? [order] : []) : [item],
          ),
        { updatedAt: queue.dataUpdatedAt },
      )
    }
  }

  async function verify(attempts = 1) {
    const pending = uncertain.value
    if (!pending || checking.value) return
    const generation = session.generation
    checking.value = true
    try {
      for (let index = 0; index < attempts; index++) {
        if (index) await new Promise((resolve) => setTimeout(resolve, 1500 * index))
        if (session.generation !== generation) return
        try {
          const current = await getOrder(pending.order.order_id)
          if (session.generation !== generation) return
          apply(current)
          lastVerified.value = Date.now()
          verificationCount.value++
          const stages = ['ACCEPTED', 'COOKING', 'READY', 'COMPLETED']
          const reached =
            current.status === pending.command.status ||
            (pending.command.status !== 'CANCELLED' &&
              stages.indexOf(current.status) > stages.indexOf(pending.command.status))
          if (reached || !isActiveOrder(current)) {
            uncertain.value = null
            state.clearPending()
            failure.value = ''
            message.value = `Заказ № ${current.order_id}: ${orderStatusLabels[current.status].toLowerCase()}. Состояние проверено.`
            void cache.invalidateQueries({ queryKey: queueKey() })
            return
          }
        } catch (error) {
          if (session.generation !== generation) return
          failure.value = errorMessage(error)
        }
      }
    } finally {
      if (session.generation === generation) checking.value = false
    }
  }

  const mutation = useMutation({
    retry: false,
    networkMode: 'always',
    mutationFn: async ({
      order,
      command,
    }: {
      order: KitchenOrder
      command: OrderStatusCommand
    }) => {
      if (!navigator.onLine)
        throw new ApiError('Нет связи. Обновите данные перед действием.', { kind: 'validation' })
      return changeOrderStatus(order, command)
    },
  })

  async function execute(order: KitchenOrder, command: OrderStatusCommand) {
    if (busyId.value !== null || uncertain.value || !session.isAuthenticated) return false
    const generation = session.generation
    busyId.value = order.order_id
    message.value = ''
    failure.value = ''
    try {
      await cache.cancelQueries({
        queryKey: scope(),
        predicate: (query) => ['queue', 'order'].includes(String(query.queryKey[2])),
      })
      if (session.generation !== generation) return false
      await session.ensureProfile()
      if (session.generation !== generation) return false
      const queueState = cache.getQueryState<KitchenOrder[]>(queueKey())
      const detailState = cache.getQueryState<KitchenOrder>(orderKey(order.order_id))
      const updatedAt = Math.max(
        queueState?.status === 'success' &&
          queueState.data?.some((item) => item.order_id === order.order_id)
          ? queueState.dataUpdatedAt
          : 0,
        detailState?.status === 'success' && detailState.data?.order_id === order.order_id
          ? detailState.dataUpdatedAt
          : 0,
      )
      if (!updatedAt || Date.now() - updatedAt > 30_000)
        throw new ApiError('Данные устарели. Обновите заказ перед действием.', {
          kind: 'validation',
        })
      state.remember(order, command)
      const updated = await mutation.mutateAsync({ order, command })
      if (session.generation !== generation) return false
      state.clearPending()
      apply(updated)
      message.value = `Заказ № ${updated.order_id}: ${orderStatusLabels[updated.status].toLowerCase()}.`
      return true
    } catch (error) {
      if (session.generation !== generation) return false
      if (error instanceof ApiError && error.outcomeUnknown) {
        uncertain.value = { order, command }
        lastVerified.value = 0
        verificationCount.value = 0
        await verify(3)
      } else {
        state.clearPending()
        failure.value = errorMessage(error)
        // A conflict may mean another employee has already changed this order.
        if (error instanceof ApiError && error.status === 409) {
          try {
            const current = await getOrder(order.order_id)
            if (session.generation === generation) apply(current)
          } catch {
            /* Keep the original conflict visible; the next read can recover. */
          }
        }
      }
      return false
    } finally {
      if (session.generation === generation) busyId.value = null
      if (session.generation === generation && !uncertain.value) {
        void cache.invalidateQueries({ queryKey: queueKey() })
        void cache.invalidateQueries({ queryKey: orderKey(order.order_id) })
      }
    }
  }

  function acknowledge() {
    if (
      !navigator.onLine ||
      verificationCount.value < 3 ||
      Date.now() - lastVerified.value > 30_000
    )
      return
    uncertain.value = null
    state.clearPending()
    failure.value = ''
    message.value = 'Состояние обновлено. При необходимости выполните новое действие осознанно.'
    void cache.invalidateQueries({ queryKey: scope() })
  }

  onMounted(() => {
    if (uncertain.value && !checking.value && busyId.value === null) void verify(3)
  })

  return {
    execute,
    verify,
    acknowledge,
    message,
    failure,
    uncertain,
    checking,
    lastVerified,
    verificationCount,
    busyId,
    blocked: computed(() => busyId.value !== null || uncertain.value !== null),
  }
}
