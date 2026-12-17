<script setup lang="ts">
import { computed, nextTick, onUnmounted, reactive, ref, useId, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/vue-query'
import Dialog from 'primevue/dialog'
import {
  Ban,
  Check,
  Copy,
  Eye,
  EyeOff,
  MapPin,
  Plus,
  RefreshCw,
  Sparkles,
  TicketPercent,
  UserPlus,
  Users,
} from '@lucide/vue'
import { useClock, placeStatusLabels } from '../../app/query'
import { ApiError, errorMessage } from '../../shared/api/errors'
import type { Employee, Place, PlacePromoCode, PlacePromoCodesPage } from '../../shared/api/models'
import {
  createAdminManager,
  createAdminPlace,
  createAdminPromoCode,
  disableAdminPromoCode,
  listAdminPromoCodes,
  listPlaces,
} from '../../shared/api/operations'
import { formatDateTime } from '../../shared/lib/format'
import { formatCoordinatesLabel } from '../place/coordinates'
import {
  buildPromoCreatePayload,
  createEmptyPromoDraft,
  formatPromoDiscount,
  formatPromoUsage,
  formatPromoValidity,
  generatePromoCodeSuggestion,
  getPromoStatus,
  promoStatusBadgeClass,
  promoStatusLabel,
} from '../promos/promoForm'
import {
  createEmptyAdminManagerDraft,
  createEmptyAdminPlaceDraft,
  validateAdminManagerDraft,
  validateAdminPlaceDraft,
} from './adminForm'

const props = defineProps<{ password: string; firstPromoPage: PlacePromoCodesPage }>()
const emit = defineEmits<{ accessDenied: [message: string] }>()
const queryClient = useQueryClient()
const queryScope = ['admin', useId()]
const placesKey = [...queryScope, 'places']
const promosKey = [...queryScope, 'promos']
const { now } = useClock()
const route = useRoute()
const router = useRouter()
const sections = [
  { id: 'places', label: 'Точки', icon: MapPin },
  { id: 'managers', label: 'Менеджеры', icon: Users },
  { id: 'promos', label: 'Промокоды', icon: TicketPercent },
] as const
const section = computed(
  () => sections.find(({ id }) => id === route.query.section)?.id ?? 'places',
)

async function focusFirstError(event: SubmitEvent) {
  const form = event.currentTarget as HTMLFormElement
  await nextTick()
  form.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus()
}

// ---------------- Точки ----------------
const placesQuery = useQuery({
  queryKey: placesKey,
  queryFn: ({ signal }) => listPlaces(signal),
  retry: false,
})

const placeDraft = reactive(createEmptyAdminPlaceDraft())
const placeErrors = ref<Record<string, string>>({})
const placeStatusMessage = ref('')
const createdPlaceId = ref<number>()
const placeSubmitError = ref('')
const placeSubmitting = ref(false)

async function submitPlace(event: SubmitEvent) {
  placeStatusMessage.value = ''
  placeSubmitError.value = ''
  const validated = validateAdminPlaceDraft(placeDraft)
  if (!validated.ok) {
    placeErrors.value = validated.errors
    await focusFirstError(event)
    return
  }
  placeErrors.value = {}
  placeSubmitting.value = true
  try {
    const created = await createAdminPlace(props.password, validated.data)
    Object.assign(placeDraft, createEmptyAdminPlaceDraft())
    createdPlaceId.value = created.id
    managerDraft.placeId = String(created.id)
    placeStatusMessage.value = `Точка «${created.name}» создана.`
    await queryClient.invalidateQueries({ queryKey: placesKey })
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      emit('accessDenied', errorMessage(error, 'admin'))
    }
    placeSubmitError.value = errorMessage(error, 'admin')
  } finally {
    placeSubmitting.value = false
  }
}

// ---------------- Менеджеры ----------------
const managerDraft = reactive(createEmptyAdminManagerDraft())
const managerErrors = ref<Record<string, string>>({})
const managerPasswordVisible = ref(false)
const managerStatusMessage = ref('')
const managerSubmitError = ref('')
const managerSubmitting = ref(false)
const createdManagers = ref<Employee[]>([])

watch(
  () => placesQuery.data.value,
  (places) => {
    if (!places?.length) return
    if (
      !managerDraft.placeId ||
      !places.some((place) => String(place.id) === managerDraft.placeId)
    ) {
      managerDraft.placeId = String(places[0]!.id)
    }
  },
  { immediate: true },
)

async function selectPlaceForManager(place: Pick<Place, 'id'>) {
  managerDraft.placeId = String(place.id)
  delete managerErrors.value.placeId
  await router.push({ path: '/admin', query: { section: 'managers' } })
  await nextTick()
  document.getElementById('manager-username')?.focus()
}

async function submitManager(event: SubmitEvent) {
  managerStatusMessage.value = ''
  managerSubmitError.value = ''
  const validated = validateAdminManagerDraft(managerDraft)
  if (!validated.ok) {
    managerErrors.value = validated.errors
    await focusFirstError(event)
    return
  }
  managerErrors.value = {}
  managerSubmitting.value = true
  try {
    const created = await createAdminManager(props.password, validated.placeId, validated.data)
    createdManagers.value = [created, ...createdManagers.value]
    Object.assign(managerDraft, createEmptyAdminManagerDraft(String(validated.placeId)))
    managerPasswordVisible.value = false
    managerStatusMessage.value = `Менеджер ${created.full_name} (@${created.username}) создан для точки #${created.place_id}.`
  } catch (error) {
    if (error instanceof ApiError) {
      if (error.status === 401) emit('accessDenied', errorMessage(error, 'admin'))
      if (error.code === 'EMPLOYEE_USERNAME_ALREADY_REGISTERED') {
        managerErrors.value = { username: 'Этот логин уже занят. Выберите другой.' }
      }
      if (error.status === 404) {
        await queryClient.invalidateQueries({ queryKey: placesKey })
      }
    }
    managerSubmitError.value = errorMessage(error, 'admin')
  } finally {
    managerSubmitting.value = false
  }
}

// ---------------- Общие промокоды ----------------
const promoDraft = reactive(createEmptyPromoDraft())
const promoErrors = ref<Record<string, string>>({})
const promoStatusMessage = ref('')
const promoSubmitError = ref('')
const promoSubmitting = ref(false)
const promoApiUnsupported = ref(false)
const disableTarget = ref<PlacePromoCode | null>(null)
const disablingPromoId = ref<number | null>(null)
const disableFeedback = ref<{ message: string; error: boolean }>()
const copiedPromoId = ref<number | null>(null)
let copyTimer: ReturnType<typeof setTimeout> | undefined
const dialogPt = {
  mask: { class: 'dialog-mask' },
  header: { class: 'dialog-header' },
  title: { class: 'dialog-title' },
  content: { class: 'dialog-content' },
  pcCloseButton: { root: { class: 'icon-button' } },
}

const globalPromosQuery = useInfiniteQuery({
  queryKey: promosKey,
  initialData: { pages: [props.firstPromoPage], pageParams: [undefined] },
  initialPageParam: undefined as string | undefined,
  retry: false,
  queryFn: async ({ pageParam, signal }) => {
    try {
      const page = await listAdminPromoCodes(
        props.password,
        { limit: 20, ...(pageParam ? { cursor: pageParam } : {}) },
        signal,
      )
      promoApiUnsupported.value = false
      return page
    } catch (error) {
      if (error instanceof ApiError && (error.status === 403 || error.status === 404)) {
        promoApiUnsupported.value = true
        return { items: [], next_cursor: null }
      }
      if (error instanceof ApiError && error.status === 401) {
        emit('accessDenied', errorMessage(error, 'admin'))
      }
      throw error
    }
  },
  getNextPageParam: (lastPage) => lastPage.next_cursor ?? undefined,
})

const globalPromos = computed(
  () => globalPromosQuery.data.value?.pages.flatMap((page) => page.items) ?? [],
)

onUnmounted(() => {
  clearTimeout(copyTimer)
  queryClient.removeQueries({ queryKey: queryScope })
})

function applyCodeSuggestion() {
  promoDraft.code = generatePromoCodeSuggestion()
  delete promoErrors.value.code
}

async function copyPromoCode(promo: PlacePromoCode) {
  disableFeedback.value = undefined
  try {
    await navigator.clipboard.writeText(promo.code)
    copiedPromoId.value = promo.promo_code_id
    clearTimeout(copyTimer)
    copyTimer = setTimeout(() => {
      copiedPromoId.value = null
    }, 1800)
  } catch {
    disableFeedback.value = {
      message: 'Не удалось скопировать код. Выделите его вручную.',
      error: true,
    }
  }
}

async function submitPromo(event: SubmitEvent) {
  promoStatusMessage.value = ''
  promoSubmitError.value = ''
  const validated = buildPromoCreatePayload(promoDraft)
  if (!validated.ok) {
    promoErrors.value = validated.errors
    await focusFirstError(event)
    return
  }
  promoErrors.value = {}
  promoSubmitting.value = true
  try {
    const created = await createAdminPromoCode(props.password, validated.data)
    Object.assign(promoDraft, createEmptyPromoDraft())
    promoApiUnsupported.value = false
    promoStatusMessage.value = `Общий промокод ${created.code} (#${created.promo_code_id}) создан для всех точек.`
    await queryClient.invalidateQueries({ queryKey: promosKey })
  } catch (error) {
    if (error instanceof ApiError) {
      if (error.status === 401) emit('accessDenied', errorMessage(error, 'admin'))
      if (error.status === 403 || error.status === 404) promoApiUnsupported.value = true
      if (error.code === 'PROMO_CODE_ALREADY_EXISTS') {
        promoErrors.value = { code: 'Такой промокод уже существует. Придумайте другой.' }
      }
    }
    promoSubmitError.value = errorMessage(error, 'admin')
  } finally {
    promoSubmitting.value = false
  }
}

async function confirmDisablePromo() {
  const promo = disableTarget.value
  if (!promo || disablingPromoId.value !== null) return
  disableTarget.value = null
  disableFeedback.value = undefined
  disablingPromoId.value = promo.promo_code_id
  try {
    await disableAdminPromoCode(props.password, promo.promo_code_id)
    disableFeedback.value = { message: `Промокод ${promo.code} отключён.`, error: false }
    await queryClient.invalidateQueries({ queryKey: promosKey })
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      emit('accessDenied', errorMessage(error, 'admin'))
    }
    disableFeedback.value = { message: errorMessage(error, 'admin'), error: true }
  } finally {
    disablingPromoId.value = null
  }
}
</script>

<template>
  <nav class="admin-navigation" aria-label="Разделы администрирования">
    <RouterLink
      v-for="item in sections"
      :key="item.id"
      v-slot="{ href, navigate }"
      :to="{ path: '/admin', query: item.id === 'places' ? {} : { section: item.id } }"
      custom
    >
      <a :href="href" :aria-current="section === item.id ? 'page' : undefined" @click="navigate">
        <component :is="item.icon" :size="20" aria-hidden="true" />{{ item.label }}
      </a>
    </RouterLink>
  </nav>

  <div v-show="section === 'places'" class="admin-section">
    <form
      class="surface admin-form"
      aria-labelledby="admin-places-title"
      novalidate
      @submit.prevent="submitPlace"
    >
      <h2 id="admin-places-title">Новая точка</h2>
      <div class="field">
        <label for="place-name">Название</label>
        <input
          id="place-name"
          v-model="placeDraft.name"
          class="input"
          maxlength="150"
          placeholder="Например, Шаурма у Парка"
          :aria-invalid="!!placeErrors.name"
          :disabled="placeSubmitting"
        />
        <span v-if="placeErrors.name" class="field-error">{{ placeErrors.name }}</span>
      </div>

      <div class="field">
        <label for="place-address">Адрес</label>
        <input
          id="place-address"
          v-model="placeDraft.address"
          class="input"
          maxlength="255"
          placeholder="Уфа, ул. Ленина, 42"
          :aria-invalid="!!placeErrors.address"
          :disabled="placeSubmitting"
        />
        <span v-if="placeErrors.address" class="field-error">{{ placeErrors.address }}</span>
      </div>

      <div class="admin-row-2">
        <div class="field">
          <label for="place-open">Открытие (Уфа)</label>
          <input
            id="place-open"
            v-model="placeDraft.opening_time"
            class="input"
            type="time"
            :aria-invalid="!!placeErrors.opening_time"
            :disabled="placeSubmitting"
          />
          <span v-if="placeErrors.opening_time" class="field-error">{{
            placeErrors.opening_time
          }}</span>
        </div>
        <div class="field">
          <label for="place-close">Закрытие (Уфа)</label>
          <input
            id="place-close"
            v-model="placeDraft.closing_time"
            class="input"
            type="time"
            :aria-invalid="!!placeErrors.closing_time"
            :disabled="placeSubmitting"
          />
          <span v-if="placeErrors.closing_time" class="field-error">{{
            placeErrors.closing_time
          }}</span>
        </div>
      </div>

      <p v-if="placeSubmitError" class="notice danger" role="alert">{{ placeSubmitError }}</p>
      <div v-if="placeStatusMessage" class="notice success">
        <p role="status">{{ placeStatusMessage }}</p>
        <button
          v-if="createdPlaceId !== undefined"
          type="button"
          class="text-button"
          @click="selectPlaceForManager({ id: createdPlaceId })"
        >
          Создать менеджера для этой точки
        </button>
      </div>

      <button type="submit" class="button primary" :disabled="placeSubmitting">
        <Plus :size="18" />{{ placeSubmitting ? 'Создаём…' : 'Создать точку' }}
      </button>
    </form>

    <section class="surface admin-list-block" aria-labelledby="admin-places-list">
      <div class="admin-card-head">
        <h2 id="admin-places-list">
          Точки
          <span v-if="placesQuery.data.value" class="admin-count numeric">{{
            placesQuery.data.value.length
          }}</span>
        </h2>
        <button
          type="button"
          class="icon-button"
          title="Обновить список точек"
          aria-label="Обновить список точек"
          :disabled="placesQuery.isFetching.value"
          @click="placesQuery.refetch()"
        >
          <RefreshCw :size="18" :class="{ spinning: placesQuery.isFetching.value }" />
        </button>
      </div>
      <p v-if="placesQuery.isPending.value" class="muted">Загружаем точки…</p>
      <p v-else-if="placesQuery.isError.value" class="notice danger">
        {{ errorMessage(placesQuery.error.value, 'admin') }}
      </p>
      <ul v-else-if="placesQuery.data.value?.length" class="admin-list">
        <li v-for="place in placesQuery.data.value" :key="place.id" class="admin-list-item">
          <div class="admin-item-main">
            <strong>{{ place.name }}</strong>
            <span class="small-label">{{ place.address }}</span>
            <span class="small-label numeric"
              >Ежедневно {{ place.opening_time.slice(0, 5) }}–{{
                place.closing_time.slice(0, 5)
              }}</span
            >
            <span class="small-label numeric"
              >ID {{ place.id
              }}<template v-if="place.coordinates">
                · {{ formatCoordinatesLabel(place.coordinates) }}</template
              ></span
            >
          </div>
          <div class="admin-item-side">
            <span class="badge" :class="place.status === 'OPEN' ? 'success' : 'warning'">
              <span class="status-dot" />{{ placeStatusLabels[place.status] ?? place.status }}
            </span>
            <button
              type="button"
              class="text-button"
              :aria-label="`Создать менеджера для точки ${place.name}`"
              @click="selectPlaceForManager(place)"
            >
              <UserPlus :size="18" aria-hidden="true" />Создать менеджера
            </button>
          </div>
        </li>
      </ul>
      <p v-else class="muted">Точек пока нет.</p>
    </section>
  </div>

  <div v-show="section === 'managers'" class="admin-section">
    <form
      class="surface admin-form"
      aria-labelledby="admin-managers-title"
      novalidate
      @submit.prevent="submitManager"
    >
      <h2 id="admin-managers-title">Новый менеджер</h2>
      <div class="field">
        <label for="manager-place">Точка</label>
        <select
          id="manager-place"
          v-model="managerDraft.placeId"
          class="input"
          :aria-invalid="!!managerErrors.placeId"
          :disabled="managerSubmitting || !placesQuery.data.value?.length"
        >
          <option value="" disabled>Выберите точку</option>
          <option
            v-for="place in placesQuery.data.value ?? []"
            :key="place.id"
            :value="String(place.id)"
          >
            #{{ place.id }} · {{ place.name }}
          </option>
        </select>
        <span v-if="managerErrors.placeId" class="field-error">{{ managerErrors.placeId }}</span>
        <p v-else-if="placesQuery.isError.value" class="field-hint">
          Не удалось загрузить список точек.
          <RouterLink to="/admin">Перейти к списку</RouterLink>
        </p>
        <p v-else-if="placesQuery.data.value?.length === 0" class="field-hint">
          <RouterLink to="/admin">Сначала создайте точку</RouterLink>
        </p>
      </div>

      <div class="field">
        <label for="manager-username">Логин</label>
        <input
          id="manager-username"
          v-model="managerDraft.username"
          class="input"
          maxlength="50"
          autocomplete="off"
          placeholder="manager_park"
          :aria-invalid="!!managerErrors.username"
          :disabled="managerSubmitting"
        />
        <span v-if="managerErrors.username" class="field-error">{{ managerErrors.username }}</span>
      </div>

      <div class="field">
        <label for="manager-fullname">Имя сотрудника</label>
        <input
          id="manager-fullname"
          v-model="managerDraft.full_name"
          class="input"
          maxlength="100"
          placeholder="Иван Иванов"
          :aria-invalid="!!managerErrors.full_name"
          :disabled="managerSubmitting"
        />
        <span v-if="managerErrors.full_name" class="field-error">{{
          managerErrors.full_name
        }}</span>
      </div>

      <div class="field">
        <label for="manager-password">Пароль (1–64 символа)</label>
        <div class="input-with-toggle">
          <input
            id="manager-password"
            v-model="managerDraft.password"
            class="input"
            :type="managerPasswordVisible ? 'text' : 'password'"
            maxlength="64"
            autocomplete="new-password"
            :aria-invalid="!!managerErrors.password"
            :disabled="managerSubmitting"
          />
          <button
            type="button"
            class="icon-button"
            :aria-label="managerPasswordVisible ? 'Скрыть пароль' : 'Показать пароль'"
            @click="managerPasswordVisible = !managerPasswordVisible"
          >
            <EyeOff v-if="managerPasswordVisible" :size="18" />
            <Eye v-else :size="18" />
          </button>
        </div>
        <span v-if="managerErrors.password" class="field-error">{{ managerErrors.password }}</span>
      </div>

      <p v-if="managerSubmitError" class="notice danger" role="alert">
        {{ managerSubmitError }}
      </p>
      <p v-if="managerStatusMessage" class="notice success" role="status">
        {{ managerStatusMessage }}
      </p>

      <button type="submit" class="button primary" :disabled="managerSubmitting">
        <UserPlus :size="18" />{{ managerSubmitting ? 'Создаём…' : 'Создать менеджера' }}
      </button>
    </form>

    <section class="surface admin-list-block" aria-labelledby="admin-manager-list">
      <h2 id="admin-manager-list">Созданы в этой сессии</h2>
      <ul v-if="createdManagers.length" class="admin-list">
        <li v-for="employee in createdManagers" :key="employee.id" class="admin-list-item">
          <div class="admin-item-main">
            <strong>{{ employee.full_name }} (@{{ employee.username }})</strong>
            <span class="small-label">Точка #{{ employee.place_id }} · ID #{{ employee.id }}</span>
          </div>
          <RouterLink to="/login" class="text-button">Войти</RouterLink>
        </li>
      </ul>
      <p v-else class="muted">Здесь появятся менеджеры, которых вы создадите на этой странице.</p>
    </section>
  </div>

  <div v-show="section === 'promos'" class="admin-section">
    <form
      class="surface admin-form"
      aria-labelledby="admin-promos-title"
      novalidate
      @submit.prevent="submitPromo"
    >
      <div>
        <h2 id="admin-promos-title">Новый общий промокод</h2>
        <p class="muted">Действует во всех точках сервиса.</p>
      </div>
      <div class="field">
        <label for="promo-code">Код промокода</label>
        <div class="input-with-toggle">
          <input
            id="promo-code"
            v-model="promoDraft.code"
            class="input"
            maxlength="32"
            placeholder="ALLSHAWARMA15"
            :aria-invalid="!!promoErrors.code"
            :disabled="promoSubmitting"
          />
          <button
            type="button"
            class="button secondary"
            :disabled="promoSubmitting"
            @click="applyCodeSuggestion"
          >
            <Sparkles :size="16" aria-hidden="true" />Придумать
          </button>
        </div>
        <span v-if="promoErrors.code" class="field-error">{{ promoErrors.code }}</span>
      </div>

      <div class="admin-row-2">
        <div class="field">
          <label for="promo-type">Тип скидки</label>
          <select
            id="promo-type"
            v-model="promoDraft.discount_type"
            class="input"
            :disabled="promoSubmitting"
          >
            <option value="PERCENT">Процент (%)</option>
            <option value="FIXED">Фиксированная (₽)</option>
          </select>
        </div>
        <div class="field">
          <label for="promo-value">
            {{ promoDraft.discount_type === 'PERCENT' ? 'Процент' : 'Сумма, ₽' }}
          </label>
          <input
            id="promo-value"
            v-model="promoDraft.discount_value"
            class="input"
            inputmode="decimal"
            :aria-invalid="!!promoErrors.discount_value"
            :disabled="promoSubmitting"
          />
          <span v-if="promoErrors.discount_value" class="field-error">{{
            promoErrors.discount_value
          }}</span>
        </div>
      </div>
      <div class="admin-row-2">
        <div class="field">
          <label for="promo-usage">Лимит использований</label>
          <select
            id="promo-usage"
            v-model="promoDraft.usageMode"
            class="input"
            :disabled="promoSubmitting"
          >
            <option value="unlimited">Без ограничений</option>
            <option value="once">Одноразовый (1)</option>
            <option value="limited">Свой лимит</option>
          </select>
        </div>
        <div v-if="promoDraft.usageMode === 'limited'" class="field">
          <label for="promo-max-uses">Максимум использований</label>
          <input
            id="promo-max-uses"
            v-model="promoDraft.max_uses"
            class="input"
            inputmode="numeric"
            :aria-invalid="!!promoErrors.max_uses"
            :disabled="promoSubmitting"
          />
          <span v-if="promoErrors.max_uses" class="field-error">{{ promoErrors.max_uses }}</span>
        </div>
      </div>

      <label class="promo-account-limit">
        <input v-model="promoDraft.once_per_user" type="checkbox" :disabled="promoSubmitting" />
        Один раз на аккаунт
      </label>
      <p v-if="promoDraft.once_per_user" class="small-label">
        Один раз для всех точек вместе. Отмена заказа сохраняет использование.
      </p>

      <div class="admin-row-2">
        <div class="field">
          <label for="promo-audience">Для кого</label>
          <select
            id="promo-audience"
            v-model="promoDraft.audienceMode"
            class="input"
            :disabled="promoSubmitting"
          >
            <option value="all">Все клиенты</option>
            <option value="user">Клиент по ID</option>
          </select>
        </div>
        <div v-if="promoDraft.audienceMode === 'user'" class="field">
          <label for="promo-user-id">ID клиента</label>
          <input
            id="promo-user-id"
            v-model="promoDraft.user_id"
            class="input"
            inputmode="numeric"
            placeholder="Например, 7"
            :aria-invalid="!!promoErrors.user_id"
            :disabled="promoSubmitting"
          />
          <span v-if="promoErrors.user_id" class="field-error">{{ promoErrors.user_id }}</span>
        </div>
      </div>

      <div class="admin-row-2">
        <div class="field">
          <label for="promo-starts">Начало действия (необязательно, Уфа)</label>
          <input
            id="promo-starts"
            v-model="promoDraft.starts_at"
            class="input"
            type="datetime-local"
            :aria-invalid="!!promoErrors.starts_at"
            :disabled="promoSubmitting"
          />
          <span v-if="promoErrors.starts_at" class="field-error">{{ promoErrors.starts_at }}</span>
        </div>
        <div class="field">
          <label for="promo-expires">Окончание (необязательно, Уфа)</label>
          <input
            id="promo-expires"
            v-model="promoDraft.expires_at"
            class="input"
            type="datetime-local"
            :aria-invalid="!!promoErrors.expires_at"
            :disabled="promoSubmitting"
          />
          <span v-if="promoErrors.expires_at" class="field-error">{{
            promoErrors.expires_at
          }}</span>
        </div>
      </div>

      <p v-if="promoSubmitError" class="notice danger" role="alert">{{ promoSubmitError }}</p>
      <p v-if="promoStatusMessage" class="notice success" role="status">
        {{ promoStatusMessage }}
      </p>

      <button type="submit" class="button primary" :disabled="promoSubmitting">
        <TicketPercent :size="18" />{{
          promoSubmitting ? 'Выпускаем…' : 'Выпустить общий промокод'
        }}
      </button>
    </form>

    <section class="surface admin-list-block" aria-labelledby="admin-promos-list">
      <div class="admin-card-head">
        <h2 id="admin-promos-list">Общие промокоды</h2>
        <button
          type="button"
          class="icon-button"
          title="Обновить общие промокоды"
          aria-label="Обновить общие промокоды"
          :disabled="globalPromosQuery.isFetching.value"
          @click="globalPromosQuery.refetch()"
        >
          <RefreshCw :size="18" :class="{ spinning: globalPromosQuery.isFetching.value }" />
        </button>
      </div>
      <p
        v-if="disableFeedback"
        class="notice"
        :class="disableFeedback.error ? 'danger' : 'success'"
        :role="disableFeedback.error ? 'alert' : 'status'"
      >
        {{ disableFeedback.message }}
      </p>
      <p v-if="promoApiUnsupported" class="notice warning" role="status">
        Список общих промокодов недоступен. Проверьте доступ и обновите список.
      </p>
      <p v-else-if="globalPromosQuery.isPending.value" class="muted">Загружаем промокоды…</p>
      <p v-else-if="globalPromosQuery.isError.value" class="notice danger">
        {{ errorMessage(globalPromosQuery.error.value, 'admin') }}
      </p>
      <ul v-else-if="globalPromos.length" class="admin-list">
        <li v-for="promo in globalPromos" :key="promo.promo_code_id" class="admin-list-item">
          <div class="admin-item-main">
            <div class="admin-promo-title">
              <code>{{ promo.code }}</code>
              <strong>{{ formatPromoDiscount(promo) }}</strong>
              <span class="badge" :class="promoStatusBadgeClass(getPromoStatus(promo, now))">
                <span class="status-dot" />{{ promoStatusLabel(getPromoStatus(promo, now)) }}
              </span>
            </div>
            <span class="small-label">
              {{ formatPromoValidity(promo) }} · {{ formatPromoUsage(promo) }}
              <template v-if="promo.user_id !== null"> · Клиент #{{ promo.user_id }}</template>
              · Создан {{ formatDateTime(promo.created_at) }}
            </span>
          </div>
          <div class="admin-item-side">
            <button
              type="button"
              class="icon-button"
              :aria-label="
                copiedPromoId === promo.promo_code_id
                  ? `${promo.code} скопирован`
                  : `Скопировать ${promo.code}`
              "
              @click="copyPromoCode(promo)"
            >
              <Check v-if="copiedPromoId === promo.promo_code_id" :size="18" />
              <Copy v-else :size="18" />
            </button>
            <button
              v-if="promo.disabled_at === null"
              type="button"
              class="text-button danger-text"
              :disabled="disablingPromoId !== null"
              @click="disableTarget = promo"
            >
              <Ban :size="16" aria-hidden="true" />{{
                disablingPromoId === promo.promo_code_id ? 'Отключаем…' : 'Отключить'
              }}
            </button>
          </div>
        </li>
      </ul>
      <p v-else class="muted">Общих промокодов пока нет.</p>
      <div v-if="!promoApiUnsupported && globalPromosQuery.hasNextPage.value">
        <button
          type="button"
          class="button secondary"
          :disabled="globalPromosQuery.isFetchingNextPage.value"
          @click="globalPromosQuery.fetchNextPage()"
        >
          {{ globalPromosQuery.isFetchingNextPage.value ? 'Загружаем…' : 'Показать ещё' }}
        </button>
      </div>
    </section>
  </div>
  <Dialog
    :visible="!!disableTarget"
    modal
    header="Отключить общий промокод?"
    :pt="dialogPt"
    @update:visible="
      (value) => {
        if (!value) disableTarget = null
      }
    "
  >
    <p v-if="disableTarget">
      Код <strong>{{ disableTarget.code }}</strong> перестанет действовать для новых заказов во всех
      точках.
    </p>
    <div class="dialog-actions">
      <button type="button" class="button secondary" @click="disableTarget = null">Отмена</button>
      <button type="button" class="button danger" @click="confirmDisablePromo">Отключить</button>
    </div>
  </Dialog>
</template>

<style scoped>
.promo-account-limit {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
}

.admin-section {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: var(--space-5);
  align-items: start;
}
.admin-form,
.admin-list-block {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: var(--space-4);
  padding: var(--space-4);
}
.admin-card-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-2);
}
.admin-card-head h2 {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}
.admin-count {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--color-surface-subtle);
  color: var(--color-text-secondary);
  font-size: 14px;
  line-height: 20px;
}
.input-with-toggle {
  display: flex;
  align-items: stretch;
  gap: var(--space-2);
}
.input-with-toggle .input {
  min-width: 0;
  flex: 1 1 0;
}
.input-with-toggle .button,
.input-with-toggle .icon-button {
  flex-shrink: 0;
}
.admin-form > .button {
  align-self: flex-start;
}
.admin-row-2 {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: var(--space-3);
}
.admin-row-2 .input {
  min-width: 0;
}
.admin-navigation {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--color-border);
  border-radius: 16px;
  background: var(--color-surface);
}
.admin-navigation a {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: var(--space-1) var(--space-2);
  min-height: 48px;
  padding: 8px 4px;
  border-radius: var(--radius-control);
  color: var(--color-text-secondary);
  font-size: 14px;
  font-weight: 500;
  line-height: 20px;
  text-align: center;
  text-decoration: none;
}
.admin-navigation a:hover {
  background: var(--color-surface-subtle);
}
.admin-navigation a[aria-current='page'] {
  background: var(--color-accent-soft);
  color: var(--color-text);
  font-weight: 600;
}
.admin-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}
.admin-list-item {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-2) var(--space-4);
  padding-block: var(--space-3);
  border-top: 1px solid var(--color-border);
}
.admin-item-main {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  flex: 1 1 220px;
  min-width: 0;
  overflow-wrap: anywhere;
}
.admin-item-side {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}
.admin-promo-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}
.admin-promo-title code {
  border-radius: 6px;
  padding: 2px 8px;
  background: var(--color-surface-subtle);
  font-size: 16px;
}
@media (max-width: 479px) {
  .admin-form > .button {
    width: 100%;
  }
  .admin-navigation a {
    flex-direction: column;
  }
}
@media (min-width: 600px) {
  .admin-row-2 {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
@media (min-width: 768px) {
  .admin-form,
  .admin-list-block {
    padding: var(--space-6);
  }
  .admin-navigation a {
    font-size: 16px;
  }
}
@media (min-width: 900px) {
  .admin-section {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
    gap: var(--space-6);
  }
}
</style>
