<script setup lang="ts">
import { ref, watch } from 'vue'
import { useSessionStore } from '../auth/session'
import { useCheckoutStore } from '../checkout/store'
import { bridge, channelName, provider, type Provider } from './launch'
import { getSubscription, listChannels, subscribe } from './gateway'

const props = defineProps<{ orderId?: number; disabled?: boolean }>()
const selected = defineModel<Provider | undefined>()
const checkout = useCheckoutStore()
const session = useSessionStore()
const options = ref<Awaited<ReturnType<typeof listChannels>>>([])
const busy = ref(false)
const hint = ref('')
let version = 0

async function load() {
  const current = ++version
  busy.value = true
  hint.value = ''
  selected.value = undefined
  options.value = []
  try {
    if (props.orderId) await checkout.waitForSubscription(props.orderId)
    if (version !== current || !session.isAuthenticated) return
    const [available, previous] = await Promise.all([listChannels(), props.orderId ? getSubscription(props.orderId) : null])
    if (version !== current) return
    options.value = available.filter(item => item.enabled && item.linked)
    if (previous?.enabled) selected.value = previous.provider ?? undefined
    if (props.orderId && checkout.notificationFailed === props.orderId && !previous?.enabled)
      hint.value = 'Заказ оформлен. Уведомления не подключились, попробуйте ещё раз.'
  } catch {
    if (version === current) hint.value = 'Уведомления временно недоступны.'
  } finally { if (version === current) busy.value = false }
}
watch(() => [props.orderId, session.generation], load, { immediate: true })

async function choose(next?: Provider) {
  const current = version
  const option = options.value.find(item => item.provider === next)
  busy.value = true
  hint.value = ''
  try {
    if (option && !option.can_notify) {
      const sdk = bridge()
      if (next === 'TELEGRAM' && provider === next && sdk?.requestWriteAccess) {
        await new Promise<void>(resolve => {
          const timer = setTimeout(resolve, 12000)
          sdk.requestWriteAccess?.(() => { clearTimeout(timer); resolve() })
        })
      }
      const available = await listChannels()
      if (!available.some(item => item.provider === next && item.can_notify)) {
        hint.value = 'Откройте личный чат с ботом, нажмите «Старт» и повторите выбор.'
        return
      }
    }
    if (version !== current) return
    if (props.orderId) await subscribe(props.orderId, next ?? null)
    if (version === current) selected.value = next
  } catch {
    if (version === current) hint.value = 'Не удалось изменить подписку. Попробуйте ещё раз.'
  } finally { if (version === current) busy.value = false }
}
</script>

<template>
  <fieldset v-if="options.length || hint || selected" class="notifications" :disabled="busy || disabled">
    <legend>Сообщить о готовности и отмене</legend>
    <button v-for="option in options" :key="option.provider" type="button" class="button button--secondary"
      :aria-pressed="selected === option.provider" @click="choose(selected === option.provider ? undefined : option.provider)">
      {{ selected === option.provider ? '✓ ' : '' }}{{ channelName[option.provider] }}
    </button>
    <button v-if="selected" type="button" class="text-link" @click="choose()">Отключить</button>
    <p v-if="hint" role="status" class="small muted">{{ hint }} <button type="button" class="text-link" @click="load">Обновить</button></p>
  </fieldset>
</template>

<style scoped>
.notifications { margin: 0; padding: 0; border: 0; display: flex; flex-wrap: wrap; align-items: center; gap: 12px; }
legend { padding: 0 0 10px; font-weight: 600; }
[aria-pressed=true] { outline: 2px solid var(--color-link); }
</style>
