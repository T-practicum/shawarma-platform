<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { useSessionStore } from '../auth/session'
import { useCheckoutStore } from '../checkout/store'
import { bridge, channelName, maxBotUrl, openMessenger, provider, type Provider } from './launch'
import { GatewayError, getSubscription, listChannels, subscribe } from './gateway'

const props = defineProps<{ orderId?: number; disabled?: boolean }>()
const selected = defineModel<Provider | undefined>()
const checkout = useCheckoutStore()
const session = useSessionStore()
const options = ref<Awaited<ReturnType<typeof listChannels>>>([])
const busy = ref(false)
const hint = ref('')
const readyMessage = ref('')
const waitingFor = ref<Provider>()
let version = 0

async function linkedChannels() {
  return (await listChannels()).filter(item => item.enabled && item.linked)
}

function canNotify(channel: Provider) {
  return options.value.find(item => item.provider === channel)?.can_notify
}

async function checkPermission(channel: Provider, current: number) {
  const available = await linkedChannels()
  if (version !== current) return false
  options.value = available
  const allowed = canNotify(channel)
  waitingFor.value = allowed === false ? channel : undefined
  if (allowed === undefined) hint.value = 'Канал больше недоступен для этого аккаунта.'
  return allowed
}

async function load() {
  const current = ++version
  busy.value = true
  hint.value = ''
  waitingFor.value = undefined
  readyMessage.value = ''
  if (props.orderId) selected.value = undefined
  options.value = []
  try {
    if (props.orderId) await checkout.waitForSubscription(props.orderId)
    if (version !== current || !session.isAuthenticated) return
    const [available, previous] = await Promise.all([linkedChannels(), props.orderId ? getSubscription(props.orderId) : null])
    if (version !== current) return
    options.value = available
    if (previous?.enabled) selected.value = previous.provider ?? undefined
    if (selected.value && canNotify(selected.value) === false) waitingFor.value = selected.value
    if (props.orderId && checkout.notificationFailed === props.orderId && !previous?.enabled)
      hint.value = 'Заказ оформлен. Уведомления не подключились, попробуйте ещё раз.'
  } catch {
    if (version === current) hint.value = 'Уведомления временно недоступны.'
  } finally { if (version === current) busy.value = false }
}
watch(() => [props.orderId, session.generation], () => {
  selected.value = undefined
  void load()
}, { immediate: true })

// Возврат из чата обновляет только доступность. Подписку меняет сам покупатель.
async function recheck() {
  const channel = waitingFor.value
  if (!channel || busy.value || props.disabled || document.hidden) return
  const current = version
  busy.value = true
  hint.value = ''
  try {
    if (await checkPermission(channel, current)) {
      readyMessage.value = selected.value === channel
        ? `Уведомления в ${channelName[channel]} снова доступны.`
        : `Чат доступен. Выберите ${channelName[channel]}, чтобы получать уведомления.`
    }
  } catch {
    if (version === current) hint.value = 'Не удалось проверить доступность чата.'
  } finally { if (version === current) busy.value = false }
}

onMounted(() => {
  document.addEventListener('visibilitychange', recheck)
  window.addEventListener('focus', recheck)
  window.addEventListener('pageshow', recheck)
})
onUnmounted(() => {
  version++
  document.removeEventListener('visibilitychange', recheck)
  window.removeEventListener('focus', recheck)
  window.removeEventListener('pageshow', recheck)
})

async function choose(next?: Provider) {
  const current = version
  busy.value = true
  hint.value = ''
  waitingFor.value = undefined
  readyMessage.value = ''
  try {
    if (next && !canNotify(next)) {
      const sdk = bridge()
      if (next === 'TELEGRAM' && provider === next && sdk?.requestWriteAccess) {
        await new Promise<void>(resolve => {
          const timer = setTimeout(resolve, 12000)
          sdk.requestWriteAccess?.(() => { clearTimeout(timer); resolve() })
        })
      }
      if (version !== current || !await checkPermission(next, current)) return
    }
    if (props.orderId) await subscribe(props.orderId, next ?? null)
    if (version === current) selected.value = next
  } catch (error) {
    if (version !== current) return
    if (next && error instanceof GatewayError && error.code === 'NOTIFICATION_CHANNEL_UNAVAILABLE') waitingFor.value = next
    else hint.value = 'Не удалось изменить подписку. Попробуйте ещё раз.'
  } finally { if (version === current) busy.value = false }
}
</script>

<template>
  <fieldset v-if="options.length || hint || selected || waitingFor" class="notifications" :disabled="busy || disabled">
    <legend>Сообщить о готовности и отмене</legend>
    <button v-for="option in options" :key="option.provider" type="button" class="button button--secondary"
      :aria-pressed="selected === option.provider" @click="choose(selected === option.provider ? undefined : option.provider)">
      {{ selected === option.provider ? '✓ ' : '' }}{{ channelName[option.provider] }}
    </button>
    <button v-if="selected" type="button" class="text-link" @click="choose()">Отключить</button>
    <div v-if="waitingFor" class="notice chat-help">
      <div class="notice__copy">
        <p role="status">Чтобы получать уведомления в {{ channelName[waitingFor] }}, откройте чат с ботом и нажмите «Старт». Затем вернитесь к заказу.</p>
        <a v-if="waitingFor === 'MAX' && maxBotUrl" class="button button--secondary" :href="maxBotUrl"
          target="_blank" rel="noopener noreferrer" @click="openMessenger($event, maxBotUrl)">Открыть чат в MAX</a>
        <p v-if="hint" role="status">{{ hint }}</p>
        <button type="button" class="text-link" @click="recheck">{{ busy ? 'Проверяем…' : 'Обновить' }}</button>
      </div>
    </div>
    <p v-else-if="readyMessage" role="status" class="small muted">{{ readyMessage }}</p>
    <p v-else-if="hint" role="status" class="small muted">{{ hint }} <button type="button" class="text-link" @click="load">Обновить</button></p>
  </fieldset>
</template>

<style scoped>
.notifications { margin: 0; padding: 0; border: 0; display: flex; flex-wrap: wrap; align-items: center; gap: 12px; min-width: 0; }
legend { padding: 0 0 10px; font-weight: 600; }
[aria-pressed=true] { outline: 2px solid var(--color-link); }
.chat-help { flex-basis: 100%; margin: 0; }
.chat-help .text-link { min-height: 44px; }
</style>
