<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { RouterLink } from 'vue-router'
import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/vue-query'
import {
  ArrowLeft,
  Ban,
  Check,
  Copy,
  Eye,
  EyeOff,
  KeyRound,
  MapPin,
  Plus,
  RefreshCw,
  Sparkles,
  TicketPercent,
  UserPlus,
} from '@lucide/vue'
import { useClock, placeStatusLabels } from '../../app/query'
import { ApiError, errorMessage } from '../../shared/api/errors'
import type { Employee, Place, PlacePromoCode } from '../../shared/api/models'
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
import { isDemoMode } from '../auth/session'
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
  loadAdminPassword,
  saveAdminPassword,
  validateAdminManagerDraft,
  validateAdminPlaceDraft,
} from './adminForm'

const queryClient = useQueryClient()
const { now } = useClock()

const initialPassword = loadAdminPassword()
const passwordInput = ref(initialPassword)
const adminPassword = ref(initialPassword)
const passwordVisible = ref(false)
const authError = ref('')

watch(passwordInput, () => {
  authError.value = ''
})

function applyPassword() {
  adminPassword.value = passwordInput.value
  saveAdminPassword(adminPassword.value)
  authError.value = ''
  if (adminPassword.value.trim()) {
    void queryClient.invalidateQueries({ queryKey: ['admin', 'promos'] })
  }
}

function syncPasswordForSubmit() {
  if (passwordInput.value !== adminPassword.value) {
    adminPassword.value = passwordInput.value
    saveAdminPassword(adminPassword.value)
  }
  return adminPassword.value
}

function clearPassword() {
  passwordInput.value = ''
  adminPassword.value = ''
  saveAdminPassword('')
  authError.value = ''
}

const hasPassword = computed(() => adminPassword.value.trim().length > 0)

// ---------------- Точки ----------------
const placesQuery = useQuery({
  queryKey: ['admin', 'places'],
  queryFn: ({ signal }) => listPlaces(signal),
  retry: false,
})

const placeDraft = reactive(createEmptyAdminPlaceDraft())
const placeErrors = ref<Record<string, string>>({})
const placeStatusMessage = ref('')
const placeSubmitError = ref('')
const placeSubmitting = ref(false)

async function submitPlace() {
  placeStatusMessage.value = ''
  placeSubmitError.value = ''
  const validated = validateAdminPlaceDraft(placeDraft)
  if (!validated.ok) {
    placeErrors.value = validated.errors
    return
  }
  placeErrors.value = {}
  placeSubmitting.value = true
  try {
    const created = await createAdminPlace(syncPasswordForSubmit(), validated.data)
    Object.assign(placeDraft, createEmptyAdminPlaceDraft())
    managerDraft.placeId = String(created.id)
    placeStatusMessage.value = `Точка «${created.name}» (#${created.id}) создана и выбрана ниже.`
    await queryClient.invalidateQueries({ queryKey: ['admin', 'places'] })
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      authError.value = errorMessage(error, 'admin')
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
    if (!managerDraft.placeId || !places.some((place) => String(place.id) === managerDraft.placeId)) {
      managerDraft.placeId = String(places[0]!.id)
    }
  },
  { immediate: true },
)

function selectPlaceForManager(place: Place) {
  managerDraft.placeId = String(place.id)
  delete managerErrors.value.placeId
}

async function submitManager() {
  managerStatusMessage.value = ''
  managerSubmitError.value = ''
  const validated = validateAdminManagerDraft(managerDraft)
  if (!validated.ok) {
    managerErrors.value = validated.errors
    return
  }
  managerErrors.value = {}
  managerSubmitting.value = true
  try {
    const created = await createAdminManager(
      syncPasswordForSubmit(),
      validated.placeId,
      validated.data,
    )
    createdManagers.value = [created, ...createdManagers.value]
    Object.assign(managerDraft, createEmptyAdminManagerDraft(String(validated.placeId)))
    managerStatusMessage.value = `Менеджер ${created.full_name} (@${created.username}) создан для точки #${created.place_id}.`
  } catch (error) {
    if (error instanceof ApiError) {
      if (error.status === 401) authError.value = errorMessage(error, 'admin')
      if (error.code === 'EMPLOYEE_USERNAME_ALREADY_REGISTERED') {
        managerErrors.value = { username: 'Этот логин уже занят. Выберите другой.' }
      }
      if (error.status === 404) {
        await queryClient.invalidateQueries({ queryKey: ['admin', 'places'] })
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
const disablingPromoId = ref<number | null>(null)
const copiedPromoId = ref<number | null>(null)
let copyTimer: ReturnType<typeof setTimeout> | undefined

const globalPromosQuery = useInfiniteQuery({
  queryKey: computed(() => ['admin', 'promos', adminPassword.value]),
  enabled: hasPassword,
  initialPageParam: undefined as string | undefined,
  retry: false,
  queryFn: async ({ pageParam, signal }) => {
    try {
      const page = await listAdminPromoCodes(
        adminPassword.value,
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
        authError.value = errorMessage(error, 'admin')
      }
      throw error
    }
  },
  getNextPageParam: (lastPage) => lastPage.next_cursor ?? undefined,
})

const globalPromos = computed(
  () => globalPromosQuery.data.value?.pages.flatMap((page) => page.items) ?? [],
)

onBeforeUnmount(() => {
  clearTimeout(copyTimer)
})

function applyCodeSuggestion() {
  promoDraft.code = generatePromoCodeSuggestion()
  delete promoErrors.value.code
}

async function copyPromoCode(promo: PlacePromoCode) {
  try {
    await navigator.clipboard?.writeText(promo.code)
    copiedPromoId.value = promo.promo_code_id
    clearTimeout(copyTimer)
    copyTimer = setTimeout(() => {
      copiedPromoId.value = null
    }, 1800)
  } catch {
    // Clipboard access may be restricted outside secure contexts.
  }
}

async function submitPromo() {
  promoStatusMessage.value = ''
  promoSubmitError.value = ''
  const validated = buildPromoCreatePayload(promoDraft)
  if (!validated.ok) {
    promoErrors.value = validated.errors
    return
  }
  promoErrors.value = {}
  promoSubmitting.value = true
  try {
    const created = await createAdminPromoCode(syncPasswordForSubmit(), validated.data)
    Object.assign(promoDraft, createEmptyPromoDraft())
    promoApiUnsupported.value = false
    promoStatusMessage.value = `Общий промокод ${created.code} (#${created.promo_code_id}) создан для всех точек.`
    await queryClient.invalidateQueries({ queryKey: ['admin', 'promos'] })
  } catch (error) {
    if (error instanceof ApiError) {
      if (error.status === 401) authError.value = errorMessage(error, 'admin')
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

async function disablePromo(promo: PlacePromoCode) {
  promoSubmitError.value = ''
  promoStatusMessage.value = ''
  disablingPromoId.value = promo.promo_code_id
  try {
    await disableAdminPromoCode(syncPasswordForSubmit(), promo.promo_code_id)
    promoStatusMessage.value = `Промокод ${promo.code} отключён.`
    await queryClient.invalidateQueries({ queryKey: ['admin', 'promos'] })
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) {
      authError.value = errorMessage(error, 'admin')
    }
    promoSubmitError.value = errorMessage(error, 'admin')
  } finally {
    disablingPromoId.value = null
  }
}
</script>

<template>
  <main class="admin-page">
    <header class="admin-header">
      <div>
        <p class="brand">
          shawarma<span>platform<span class="brand-dot">.</span></span>
        </p>
        <p class="eyebrow">АДМИНИСТРАТОР ПЛАТФОРМЫ</p>
        <h1>Управление сервисом</h1>
        <p class="muted">Добавление точек, выпуск менеджеров и общих промокодов.</p>
      </div>
      <div class="admin-header-actions">
        <RouterLink to="/login" class="button secondary">
          <ArrowLeft :size="18" />Вход для персонала
        </RouterLink>
      </div>
    </header>

    <div v-if="isDemoMode" class="notice info">
      <strong>Демо-режим</strong>
      <p>
        Используйте пароль <code>demo-admin</code>. Созданные точки и менеджеры сразу появятся в
        демо-входе на странице персонала.
      </p>
    </div>

    <section class="surface admin-card" aria-labelledby="admin-auth-title">
      <div class="admin-card-head">
        <div>
          <span class="eyebrow">ДОСТУП</span>
          <h2 id="admin-auth-title"><KeyRound :size="20" />Пароль администратора</h2>
        </div>
        <span class="badge" :class="hasPassword ? 'success' : 'warning'">
          <span class="status-dot" />{{ hasPassword ? 'Указан' : 'Не указан' }}
        </span>
      </div>
      <p class="muted">
        Передаётся в заголовке <code>X-Admin-Password</code> и хранится только в этой вкладке.
      </p>
      <form class="admin-password-row" novalidate @submit.prevent="applyPassword">
        <div class="field admin-password-field">
          <label for="admin-password">Секрет <code>ADMIN_PASSWORD</code></label>
          <div class="input-with-toggle">
            <input
              id="admin-password"
              v-model="passwordInput"
              class="input"
              :type="passwordVisible ? 'text' : 'password'"
              autocomplete="off"
              placeholder="Введите пароль администратора"
              :aria-invalid="!!authError"
            />
            <button
              type="button"
              class="icon-button"
              :aria-label="passwordVisible ? 'Скрыть пароль' : 'Показать пароль'"
              @click="passwordVisible = !passwordVisible"
            >
              <EyeOff v-if="passwordVisible" :size="18" />
              <Eye v-else :size="18" />
            </button>
          </div>
          <span v-if="authError" class="field-error">{{ authError }}</span>
        </div>
        <button
          type="submit"
          class="button primary"
          :disabled="!passwordInput.trim()"
        >
          Применить
        </button>
        <button
          v-if="passwordInput || adminPassword"
          type="button"
          class="button secondary"
          @click="clearPassword"
        >
          Очистить
        </button>
      </form>
    </section>

    <div class="admin-grid">
      <!-- Точки -->
      <section class="surface admin-card" aria-labelledby="admin-places-title">
        <div class="admin-card-head">
          <div>
            <span class="eyebrow">ТОЧКИ СЕРВИСА</span>
            <h2 id="admin-places-title"><MapPin :size="20" />Новая точка</h2>
          </div>
          <button
            type="button"
            class="icon-button"
            title="Обновить список точек"
            aria-label="Обновить список точек"
            :disabled="placesQuery.isFetching.value"
            @click="placesQuery.refetch()"
          >
            <RefreshCw :size="18" />
          </button>
        </div>

        <form class="admin-form" novalidate @submit.prevent="submitPlace">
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
          <p v-if="placeStatusMessage" class="notice success" role="status">
            {{ placeStatusMessage }}
          </p>

          <button type="submit" class="button primary" :disabled="placeSubmitting">
            <Plus :size="18" />{{ placeSubmitting ? 'Создаём…' : 'Создать точку' }}
          </button>
        </form>

        <div class="admin-list-block">
          <h3>Список точек ({{ placesQuery.data.value?.length ?? 0 }})</h3>
          <p v-if="placesQuery.isPending.value" class="muted">Загружаем точки…</p>
          <p v-else-if="placesQuery.isError.value" class="notice danger">
            {{ errorMessage(placesQuery.error.value, 'admin') }}
          </p>
          <ul v-else-if="placesQuery.data.value?.length" class="admin-list">
            <li v-for="place in placesQuery.data.value" :key="place.id" class="admin-list-item">
              <div class="admin-item-main">
                <strong>#{{ place.id }} · {{ place.name }}</strong>
                <span class="small-label">{{ place.address }}</span>
                <span class="small-label numeric"
                  >Ежедневно {{ place.opening_time.slice(0, 5) }}–{{
                    place.closing_time.slice(0, 5)
                  }}</span
                >
                <span class="small-label numeric">{{
                  formatCoordinatesLabel(place.coordinates)
                }}</span>
              </div>
              <div class="admin-item-side">
                <span
                  class="badge"
                  :class="place.status === 'OPEN' ? 'success' : 'warning'"
                >
                  <span class="status-dot" />{{ placeStatusLabels[place.status] ?? place.status }}
                </span>
                <button
                  type="button"
                  class="text-button"
                  @click="selectPlaceForManager(place)"
                >
                  Выбрать
                </button>
              </div>
            </li>
          </ul>
          <p v-else class="muted">Точек пока нет.</p>
        </div>
      </section>

      <!-- Менеджеры -->
      <section class="surface admin-card" aria-labelledby="admin-managers-title">
        <div class="admin-card-head">
          <div>
            <span class="eyebrow">ПЕРСОНАЛ</span>
            <h2 id="admin-managers-title"><UserPlus :size="20" />Менеджер точки</h2>
          </div>
        </div>

        <form class="admin-form" novalidate @submit.prevent="submitManager">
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
            <span v-if="managerErrors.placeId" class="field-error">{{
              managerErrors.placeId
            }}</span>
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
            <span v-if="managerErrors.username" class="field-error">{{
              managerErrors.username
            }}</span>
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
            <span v-if="managerErrors.password" class="field-error">{{
              managerErrors.password
            }}</span>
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

        <div v-if="createdManagers.length" class="admin-list-block">
          <h3>Созданы в этой сессии</h3>
          <ul class="admin-list">
            <li
              v-for="employee in createdManagers"
              :key="employee.id"
              class="admin-list-item"
            >
              <div class="admin-item-main">
                <strong>{{ employee.full_name }} (@{{ employee.username }})</strong>
                <span class="small-label">Точка #{{ employee.place_id }} · ID #{{ employee.id }}</span>
              </div>
              <RouterLink to="/login" class="text-button">Войти</RouterLink>
            </li>
          </ul>
        </div>
      </section>
    </div>

    <!-- Промокоды на все точки -->
    <section class="surface admin-card" aria-labelledby="admin-promos-title">
      <div class="admin-card-head">
        <div>
          <span class="eyebrow">ПРОМОКОДЫ НА ВСЕ ТОЧКИ</span>
          <h2 id="admin-promos-title"><TicketPercent :size="20" />Общие промокоды сервиса</h2>
        </div>
        <button
          v-if="hasPassword"
          type="button"
          class="icon-button"
          title="Обновить общие промокоды"
          aria-label="Обновить общие промокоды"
          :disabled="globalPromosQuery.isFetching.value"
          @click="globalPromosQuery.refetch()"
        >
          <RefreshCw :size="18" />
        </button>
      </div>

      <div v-if="promoApiUnsupported" class="notice warning" role="status">
        <strong>Бэкенд пока не принимает общие промокоды</strong>
        <p>
          БД уже поддерживает <code>place_id = NULL</code>, но сервер вернул
          <code>403/404</code> для <code>/api/v1/admin/promo-codes</code>. Как только бэкенд
          откроет ручку <code>POST /api/v1/admin/promo-codes</code> (и опционально
          <code>GET</code>/<code>DELETE</code>), форма заработает без доработок фронта. В
          демо-режиме (<code>npm run dev:demo</code>) всё работает уже сейчас.
        </p>
      </div>

      <form class="admin-form" novalidate @submit.prevent="submitPromo">
        <div class="admin-row-2">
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
                <Sparkles :size="16" />Код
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
          <div v-else class="field">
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
        </div>

        <div class="admin-row-2">
          <div v-if="promoDraft.usageMode === 'limited'" class="field">
            <label for="promo-audience-limited">Для кого</label>
            <select
              id="promo-audience-limited"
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
            <span v-if="promoErrors.starts_at" class="field-error">{{
              promoErrors.starts_at
            }}</span>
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

      <div v-if="hasPassword && !promoApiUnsupported" class="admin-list-block">
        <h3>Выпущенные общие промокоды</h3>
        <p v-if="globalPromosQuery.isPending.value" class="muted">Загружаем промокоды…</p>
        <p v-else-if="globalPromosQuery.isError.value" class="notice danger">
          {{ errorMessage(globalPromosQuery.error.value, 'admin') }}
        </p>
        <ul v-else-if="globalPromos.length" class="admin-list">
          <li
            v-for="promo in globalPromos"
            :key="promo.promo_code_id"
            class="admin-list-item"
          >
            <div class="admin-item-main">
              <div class="admin-promo-title">
                <code>{{ promo.code }}</code>
                <strong>{{ formatPromoDiscount(promo) }}</strong>
                <span class="badge" :class="promoStatusBadgeClass(getPromoStatus(promo, now))">
                  <span class="status-dot" />{{
                    promoStatusLabel(getPromoStatus(promo, now))
                  }}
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
                :aria-label="`Скопировать ${promo.code}`"
                @click="copyPromoCode(promo)"
              >
                <Check v-if="copiedPromoId === promo.promo_code_id" :size="18" />
                <Copy v-else :size="18" />
              </button>
              <button
                v-if="promo.disabled_at === null"
                type="button"
                class="text-button danger-text"
                :disabled="disablingPromoId === promo.promo_code_id"
                @click="disablePromo(promo)"
              >
                <Ban :size="16" />Отключить
              </button>
            </div>
          </li>
        </ul>
        <p v-else class="muted">Общих промокодов пока нет.</p>
        <div v-if="globalPromosQuery.hasNextPage.value">
          <button
            type="button"
            class="button secondary"
            :disabled="globalPromosQuery.isFetchingNextPage.value"
            @click="globalPromosQuery.fetchNextPage()"
          >
            {{ globalPromosQuery.isFetchingNextPage.value ? 'Загружаем…' : 'Показать ещё' }}
          </button>
        </div>
      </div>
    </section>
  </main>
</template>

<style scoped>
.admin-page {
  max-width: 1120px;
  margin: 0 auto;
  padding: var(--space-6) var(--space-4) var(--space-12);
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
}

.admin-header {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: flex-end;
  gap: var(--space-4);
}

.admin-header h1 {
  margin-top: var(--space-1);
}

.admin-header-actions {
  display: flex;
  gap: var(--space-3);
}

.admin-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-5);
  align-items: start;
}

.admin-card {
  padding: var(--space-5);
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}

.admin-card-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: var(--space-3);
}

.admin-card-head h2 {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.admin-password-row {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: var(--space-3);
}

.admin-password-field {
  flex: 1 1 280px;
}

.input-with-toggle {
  display: flex;
  align-items: stretch;
  gap: var(--space-2);
}

.input-with-toggle .input {
  flex: 1 1 auto;
}

.admin-form {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}

.admin-row-2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-3);
}

.admin-list-block {
  border-top: 1px solid var(--color-border);
  padding-top: var(--space-4);
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}

.admin-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
}

.admin-list-item {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-control);
  background: var(--color-surface-subtle);
}

.admin-item-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1 1 220px;
  min-width: 0;
}

.admin-item-side {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.admin-promo-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

@media (max-width: 860px) {
  .admin-grid,
  .admin-row-2 {
    grid-template-columns: 1fr;
  }
}
</style>
