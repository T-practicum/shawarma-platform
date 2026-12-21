<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Eye, EyeOff, MessageSquareText, ShoppingBag, LoaderCircle, ShieldCheck } from '@lucide/vue'
import { api, ApiError, errorMessage } from '@/shared/api/client'
import { routeId, safeReturnPath } from '@/shared/lib/navigation'
import { useSessionStore } from '@/modules/auth/session'
import { useDraftStore } from '@/modules/catalog/draft'
import { provider, channelName, maxBotUrl, openMessenger } from '@/modules/miniapp/launch'
import { exchange, GatewayError, launchError, linkMiniapp, registerMiniapp, ticket } from '@/modules/miniapp/gateway'
import type { TokenResponse } from '@/shared/api/schemas'
const route = useRoute()
const router = useRouter()
const session = useSessionStore()
const draft = useDraftStore()
const register = computed(() => route.path === '/register')
const returnTo = computed(() => safeReturnPath(route.query.returnTo, draft.placeId && draft.itemId ? `/places/${draft.placeId}/items/${draft.itemId}` : '/'))
const forFavorites = computed(() => route.query.intent === 'favorites' || returnTo.value === '/favorites')
const reviewsRoute = computed(() => {
  const target = router.resolve(returnTo.value)
  return target.name === 'place-reviews' ? target : null
})
const backTo = computed(() => {
  const target = reviewsRoute.value
  if (target) {
    const id = routeId(target.params.placeId)
    return id === null ? '/' : { path: `/places/${id}`, query: { category: target.query.category } }
  }
  return returnTo.value === '/favorites' ? '/' : returnTo.value
})
const authHeading = computed(() => {
  if (register.value) return 'Создайте аккаунт'
  if (reviewsRoute.value) return 'Войдите, чтобы посмотреть отзывы'
  if (forFavorites.value) return 'Войдите для доступа к избранному'
  return 'Войдите, чтобы продолжить заказ'
})
const authDescription = computed(() => {
  if (reviewsRoute.value) return 'После входа откроем отзывы о выбранной точке.'
  if (register.value) return 'Имя поможет выдать ваш заказ на кассе.'
  if (forFavorites.value) return 'Избранные точки сохраняются в вашем аккаунте.'
  return 'Заказы и корзина будут под рукой.'
})
const name = ref('')
const phone = ref(typeof route.query.phone === 'string' ? route.query.phone : '')
const password = ref('')
const showPassword = ref(false)
const busy = ref(false)
const existing = ref(false)
const verified = ref<TokenResponse | null>(null)
const messenger = provider ? channelName[provider] : ''
async function continueMiniapp() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    if (!ticket.value) {
      await exchange()
    } else {
      const token = verified.value ?? await registerMiniapp()
      if (verified.value) await linkMiniapp(token.access_token)
      verified.value = null
      ticket.value = ''
      session.login(token, false)
    }
    if (session.isAuthenticated) await router.replace(returnTo.value)
  } catch (cause) {
    verified.value = null
    existing.value = false
    ticket.value = ''
    if (cause instanceof GatewayError && cause.code === 'MESSENGER_IDENTITY_CONFLICT') {
      error.value = 'К аккаунту уже подключён другой профиль. Проверьте аккаунт и повторите вход.'
    } else {
      await exchange()
      if (session.isAuthenticated) await router.replace(returnTo.value)
      else if (ticket.value) error.value = 'Не удалось подтвердить вход. Повторите попытку.'
    }
  } finally { busy.value = false }
}
const retryingRestore = ref(false)
const stage = ref<'register' | 'login'>('login')
const error = ref('')
const accountCreatedNotice = computed(() => error.value.startsWith('Аккаунт создан.'))
const sessionEndedNotice = computed(() =>
  !register.value &&
  !error.value &&
  route.query.registered !== '1' &&
  (session.logoutReason === 'expired' || session.logoutReason === 'unauthorized'),
)
const suggestLogin = ref(false)
const touched = reactive({ name: false, phone: false, password: false })
const form = ref<HTMLFormElement>()
let controller: AbortController | undefined
function normalizePhone(value: string) {
  if (/[^\d+\s()-]/.test(value)) return ''
  let digits = value.replace(/\D/g, '')
  if (digits.length === 10) digits = `7${digits}`
  if (digits.length === 11 && digits.startsWith('8')) digits = `7${digits.slice(1)}`
  return `+${digits}`
}
function passwordError() {
  const points = [...password.value]
  if (points.some(value => value.length === 1 && value.charCodeAt(0) >= 0xd800 && value.charCodeAt(0) <= 0xdfff)) return 'Пароль содержит некорректный символ. Введите его заново.'
  if (points.length === 0) return 'Введите пароль'
  if (register.value && points.length < 8) return 'Пароль должен содержать не меньше 8 символов'
  if (points.length > 64) return 'Пароль должен содержать не больше 64 символов'
  return ''
}
const errors = computed(() => ({
  name: register.value && (name.value.trim().length < 2 || name.value.trim().length > 100) ? 'Имя — от 2 до 100 символов' : '',
  phone: /^\+7\d{10}$/.test(normalizePhone(phone.value)) ? '' : 'Введите телефон в формате +7 999 123-45-67',
  password: passwordError(),
}))
const switchQuery = computed(() => ({ returnTo: returnTo.value, ...(forFavorites.value ? { intent: 'favorites' } : {}), ...(phone.value ? { phone: phone.value } : {}) }))
watch(() => route.path, () => { error.value = ''; suggestLogin.value = false; touched.name = false; touched.phone = false; touched.password = false })
watch(() => route.query.phone, (value) => { if (typeof value === 'string') phone.value = value })
watch(() => session.isAuthenticated, (authenticated) => { if (authenticated && !busy.value) void router.replace(returnTo.value) })
onMounted(() => { if (session.isAuthenticated) void router.replace(returnTo.value) })
onBeforeUnmount(() => { controller?.abort(); password.value = '' })
async function retryRestoreSession() {
  if (retryingRestore.value || busy.value) return
  retryingRestore.value = true
  try {
    if (await session.retryRestore()) await router.replace(returnTo.value)
  } finally {
    retryingRestore.value = false
  }
}
async function submit() {
  if (busy.value) return
  touched.name = true; touched.phone = true; touched.password = true
  error.value = ''; suggestLogin.value = false
  if (errors.value.name || errors.value.phone || errors.value.password) {
    await nextTick(); form.value?.querySelector<HTMLInputElement>('[aria-invalid="true"]')?.focus(); return
  }
  busy.value = true
  controller = new AbortController()
  const generation = session.generation
  let accountCreated = false
  try {
    const credentials = { phone: normalizePhone(phone.value), password: password.value }
    if (register.value) {
      stage.value = 'register'
      await api.register({ name: name.value.trim(), ...credentials }, controller.signal)
      accountCreated = true
    }
    if (session.generation !== generation) return
    stage.value = 'login'
    const token = await api.login(credentials, controller.signal)
    if (session.generation !== generation) return
    if (messenger) {
      password.value = ''
      verified.value = token
      return
    }
    session.login(token)
    touched.password = false
    password.value = ''
    // Adding the selected dish remains an explicit action after the return.
    await router.replace(returnTo.value)
  } catch (caught) {
    if (session.generation !== generation) return
    if (accountCreated) {
      password.value = ''
      await router.replace({ path: '/login', query: { ...switchQuery.value, registered: '1' } })
      error.value = 'Аккаунт создан. Войдите, чтобы продолжить.'
    } else {
      error.value = errorMessage(caught)
      if (register.value && caught instanceof ApiError && caught.code === 'PHONE_ALREADY_REGISTERED') suggestLogin.value = true
      else if (register.value && caught instanceof ApiError && caught.outcomeUnknown) {
        error.value = 'Ответ не пришёл. Аккаунт мог быть создан. Попробуйте войти с этим телефоном.'
        suggestLogin.value = true
      }
    }
  } finally { busy.value = false }
}
</script>

<template>
  <main id="main-content" class="auth-page">
    <RouterLink :to="backTo" class="back-link"><ArrowLeft :size="18" aria-hidden="true" />{{ reviewsRoute ? 'К меню' : 'Вернуться к выбору' }}</RouterLink>
    <div class="auth-layout">
      <aside v-if="reviewsRoute" class="auth-context"><span class="auth-context__symbol"><MessageSquareText :size="36" aria-hidden="true" /></span><h2>Оценки покупателей</h2><p>Отзывы оставляют покупатели, которые уже получили заказ.</p></aside>
      <aside v-else class="auth-context"><span class="auth-context__symbol"><ShoppingBag :size="36" aria-hidden="true" /></span><h2>Ваш заказ — в ваших руках</h2><p>Выберите блюда, заберите в удобной точке и оплатите на кассе.</p><p v-if="draft.itemId">Выбранное блюдо и опции сохранены. После входа вернёмся к ним.</p><div class="row small muted"><ShieldCheck :size="20" aria-hidden="true" />Ваши заказы доступны только вам</div></aside>
      <section class="surface auth-card">
        <div class="auth-card__heading"><h1>{{ authHeading }}</h1><p class="small muted">{{ authDescription }}</p></div>
        <div v-if="session.restoreError" class="notice notice--warning" role="status"><div class="notice__copy"><p>Не удалось проверить сохранённую сессию: {{ errorMessage(session.restoreError) }}</p><button type="button" class="button button--secondary" :disabled="retryingRestore || busy" @click="retryRestoreSession">{{ retryingRestore ? 'Проверяем…' : 'Повторить проверку' }}</button></div></div>
        <div v-else-if="sessionEndedNotice" class="notice notice--warning" role="status">Сессия завершилась. Войдите снова, чтобы продолжить.</div>
        <div v-if="route.query.registered === '1' && !error" class="notice notice--success" role="status">Аккаунт создан. Войдите, чтобы продолжить.</div>
        <div v-if="error" class="notice" :class="accountCreatedNotice ? 'notice--success' : 'notice--error'" role="alert"><div class="notice__copy"><p>{{ error }}</p><RouterLink v-if="suggestLogin" :to="{ path: '/login', query: switchQuery }" class="text-link">Войти с этим телефоном</RouterLink></div></div>
        <div v-if="messenger" class="auth-form">
          <div v-if="launchError" class="notice notice--warning">
            <div class="notice__copy">
              <p role="status">{{ launchError }}</p>
              <a v-if="provider === 'MAX' && maxBotUrl" :href="maxBotUrl" class="text-link"
                target="_blank" rel="noopener noreferrer" @click="openMessenger($event, maxBotUrl)">Открыть чат в MAX</a>
            </div>
          </div>
          <p v-if="verified">Привязать {{ messenger }} к аккаунту с телефоном {{ phone }}?</p>
          <button v-if="!existing || verified" class="button button--primary button--full" type="button" :disabled="busy" @click="continueMiniapp">
            {{ verified ? 'Подтвердить привязку' : ticket ? `Продолжить с ${messenger}` : 'Повторить вход' }}
          </button>
          <button v-if="ticket" type="button" class="text-link" :disabled="busy" @click="existing = !existing; verified = null; error = ''">
            {{ existing ? 'Вернуться к выбору' : 'Войти в аккаунт Шаурмы' }}
          </button>
        </div>
        <form v-if="!messenger || (existing && !verified && ticket)" ref="form" class="auth-form" novalidate @submit.prevent="submit">
          <div v-if="register" class="form-field"><label for="customer-name">Имя</label><input id="customer-name" v-model="name" name="name" autocomplete="given-name" :disabled="busy" :aria-invalid="touched.name && !!errors.name" :aria-describedby="touched.name && errors.name ? 'name-error' : undefined" @blur="touched.name = true" /><p v-if="touched.name && errors.name" id="name-error" class="field-error">{{ errors.name }}</p></div>
          <div class="form-field"><label for="customer-phone">Телефон</label><input id="customer-phone" v-model="phone" name="phone" type="tel" inputmode="tel" autocomplete="tel" placeholder="+7 999 123-45-67" :disabled="busy" :aria-invalid="touched.phone && !!errors.phone" :aria-describedby="touched.phone && errors.phone ? 'phone-error' : undefined" @blur="touched.phone = true" /><p v-if="touched.phone && errors.phone" id="phone-error" class="field-error">{{ errors.phone }}</p></div>
          <div class="form-field"><label for="customer-password">Пароль</label><div class="password-field"><input id="customer-password" v-model="password" name="password" :type="showPassword ? 'text' : 'password'" :autocomplete="register ? 'new-password' : 'current-password'" :disabled="busy" :aria-invalid="touched.password && !!errors.password" :aria-describedby="touched.password && errors.password ? 'password-error' : register ? 'password-hint' : undefined" @blur="touched.password = true" /><button type="button" class="icon-button" :aria-label="showPassword ? 'Скрыть пароль' : 'Показать пароль'" :aria-pressed="showPassword" :disabled="busy" @click="showPassword = !showPassword"><EyeOff v-if="showPassword" :size="20" aria-hidden="true" /><Eye v-else :size="20" aria-hidden="true" /></button></div><p v-if="touched.password && errors.password" id="password-error" class="field-error">{{ errors.password }}</p><p v-else-if="register" id="password-hint" class="field-hint">От 8 до 64 символов</p></div>
          <div class="auth-form__footer"><button type="submit" class="button button--primary button--full" :disabled="busy"><LoaderCircle v-if="busy" class="spin" :size="20" aria-hidden="true" />{{ busy ? stage === 'register' ? 'Создаём аккаунт…' : 'Входим…' : register ? 'Создать аккаунт' : 'Войти' }}</button><p v-if="draft.itemId && !reviewsRoute && !provider" class="field-hint">Выбранное блюдо сохранено. После входа вы сможете проверить и добавить его.</p></div>
        </form>
        <p v-if="!messenger" class="auth-switch">{{ register ? 'Уже есть аккаунт?' : 'Впервые здесь?' }}<RouterLink :to="{ path: register ? '/login' : '/register', query: switchQuery }" class="text-link">{{ register ? 'Войти' : 'Создать аккаунт' }}</RouterLink></p>
      </section>
    </div>
  </main>
</template>
