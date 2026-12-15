<script setup lang="ts">
import { onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { z } from 'zod'
import { authorized, clearPairingCode, exchange, gateway, GatewayError, initData, launchError, listChannels, pairingCode } from './gateway'
import { channelName, openMessenger, provider, type Provider } from './launch'
import { useSessionStore } from '../auth/session'
import { queryClient } from '@/shared/api/cache'
import { environment, readStorage, writeStorage } from '@/shared/lib/storage'

const session = useSessionStore()
const router = useRouter()
const target = ref<Provider>()
const link = ref('')
const code = ref('')
const id = ref('')
const busy = ref(false)
const message = ref('')
let timer: ReturnType<typeof setTimeout> | undefined
let closed = false
const comparison = z.string().regex(/^\d{6}$/)
const path = '/auth/miniapp/pairings'
const owner = session.capture()
const storageKey = `shawarma-client:${environment}:${owner?.userId}:pairing`

function resetPairing() {
  clearTimeout(timer)
  id.value = ''
  code.value = ''
  link.value = ''
  writeStorage('session', storageKey, null)
}

async function perform(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  message.value = ''
  try { await action() }
  catch (error) {
    message.value = error instanceof GatewayError && error.code === 'AUTHENTICATION_FAILED'
      ? 'Ссылка или данные запуска устарели. Создайте новую ссылку в исходном окне.'
      : 'Не удалось подтвердить привязку. Проверьте аккаунт и срок действия ссылки.'
  }
  finally { busy.value = false }
}

async function connected() {
  resetPairing()
  await queryClient.invalidateQueries({ queryKey: ['private', owner?.userId, owner?.generation, 'bot-channels'] })
  await router.replace('/orders')
}

async function check() {
  if (closed || !owner || !session.matches(owner)) return
  clearTimeout(timer)
  const current = id.value
  try {
    const result = await authorized(`${path}/${current}`, z.object({ state: z.string(), comparison_code: comparison.nullish() }))
    if (closed || id.value !== current) return
    message.value = ''
    if (result.state === 'EXPIRED') {
      resetPairing()
      message.value = 'Срок ссылки истёк. Создайте новую.'
    } else if (result.state === 'CONFLICT') {
      resetPairing()
      message.value = 'Этот профиль уже подключён к другому аккаунту.'
    } else if (result.state === 'CONFIRMED') {
      await connected()
    } else if (result.comparison_code) code.value = result.comparison_code
    else if (!closed) timer = setTimeout(check, 2500)
  } catch { if (id.value === current) message.value = 'Не удалось проверить заявку. Попробуйте ещё раз.' }
}

async function create() {
  const result = await authorized(path, z.object({ pairing_id: z.uuid(), launch_url: z.url().startsWith('https://') }), { provider: target.value })
  const host = target.value === 'MAX' ? 'max.ru' : 't.me'
  if (new URL(result.launch_url).origin !== `https://${host}`) throw new Error('Неверная ссылка на бота')
  id.value = result.pairing_id
  writeStorage('session', storageKey, id.value)
  link.value = result.launch_url
  await check()
}

async function claim() {
  const response = await gateway(`${path}/claim`, z.object({ comparison_code: comparison }), { pairing_code: pairingCode, init_data: initData })
  code.value = response.comparison_code
}

async function confirm() {
  await authorized(`${path}/${id.value}/confirm`, z.object({ state: z.literal('CONFIRMED') }), { comparison_code: code.value })
  await connected()
}

async function finish() {
  await exchange()
  if (!session.isAuthenticated) message.value = launchError.value || 'Сначала подтвердите код в исходном окне.'
  else await router.replace('/orders')
}

if (!pairingCode && owner) void perform(async () => {
  const options = await listChannels()
  target.value = options.find(item => item.enabled && !item.linked && item.provider !== provider)?.provider
  if (!target.value) {
    resetPairing()
    message.value = 'Нет доступных мессенджеров для подключения.'
    return
  }
  const saved = z.uuid().safeParse(readStorage('session', storageKey))
  if (saved.success) {
    id.value = saved.data
    await check()
  }
})
watch(() => session.generation, () => {
  if (owner && !session.matches(owner)) {
    resetPairing()
    void router.replace('/')
  }
})
onUnmounted(() => {
  closed = true
  clearTimeout(timer)
  clearPairingCode()
})
</script>

<template>
  <main id="main-content" class="page">
    <RouterLink to="/" class="back-link">В меню</RouterLink>
    <section class="surface connect">
      <h1>Подключить мессенджер</h1>
      <p v-if="message" role="status">{{ message }}</p>
      <p v-if="code">Сверьте код в обоих окнах <strong>{{ code }}</strong></p>
      <template v-if="pairingCode && provider">
        <p>Подтверждайте только свою заявку. Связанный профиль получит доступ к заказам.</p>
        <button class="button button--primary" :disabled="busy" @click="perform(code ? finish : claim)">
          {{ code ? 'Я подтвердил код в другом окне' : `Подключить ${channelName[provider]}` }}
        </button>
      </template>
      <template v-else-if="target">
        <button v-if="code" class="button button--primary" :disabled="busy" @click="perform(confirm)">Коды совпадают, привязать</button>
        <template v-else-if="id">
          <p>Откройте ссылку в другом мессенджере и вернитесь сюда, чтобы сверить код.</p>
          <a v-if="link" :href="link" target="_blank" rel="noopener noreferrer" class="button button--primary"
            @click="openMessenger($event, link)">Открыть {{ channelName[target] }}</a>
          <button type="button" class="text-link" :disabled="busy" @click="perform(check)">Проверить заявку</button>
          <button type="button" class="text-link" :disabled="busy" @click="resetPairing">Начать заново</button>
        </template>
        <button v-else class="button button--primary" :disabled="busy" @click="perform(create)">Создать ссылку для {{ channelName[target] }}</button>
      </template>
      <RouterLink v-else-if="!session.isAuthenticated" to="/login?returnTo=/connect" class="text-link">Войти в аккаунт</RouterLink>
    </section>
  </main>
</template>

<style scoped>
.connect { max-width: 520px; padding: 24px; display: grid; gap: 16px; }
strong { display: block; font-size: 32px; letter-spacing: .12em; }
</style>
