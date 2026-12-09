<script setup lang="ts">
import { MapPin, Clock, Store, Compass } from '@lucide/vue'
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import Dialog from 'primevue/dialog'
import { usePlace, useManagedPlace, useClock, placeStatusLabels } from '../../app/query'
import { errorMessage } from '../../shared/api/errors'
import type { PlaceCoordinates } from '../../shared/api/models'
import { formatTime } from '../../shared/lib/format'
import { resolvePhotoUrl } from '../../shared/lib/media'
import PhotoUploader from '../../shared/ui/PhotoUploader.vue'
import { useSessionStore } from '../auth/session'
import { usePlaceActions } from './usePlaceActions'
import PlaceMapDialog from './PlaceMapDialog.vue'
import {
  coordinatesEqual,
  coordinatesToDraft,
  formatCoordinatesLabel,
  parseCoordinatesDraft,
  type CoordinatesDraft,
} from './coordinates'
import { scheduleErrors, schedulePatch, type Schedule } from './schedule'

const session = useSessionStore()
const place = usePlace()
const managed = useManagedPlace()
const actions = usePlaceActions()
const { now, online } = useClock()
const displayPlace = computed(() => (session.canManage ? managed.data.value : place.data.value))
const placePhotoUrl = computed(() => resolvePhotoUrl(displayPlace.value?.photo))
const placePhotoFailed = ref(false)
watch(placePhotoUrl, () => {
  placePhotoFailed.value = false
})
const statusError = computed(() => (session.canManage ? managed.error.value : place.error.value))
const updatedAt = computed(() =>
  session.canManage ? managed.dataUpdatedAt.value : place.dataUpdatedAt.value,
)
const stale = computed(
  () =>
    !online.value ||
    !!statusError.value ||
    !updatedAt.value ||
    now.value - updatedAt.value > 30_000,
)
const refreshing = computed(
  () => place.isFetching.value || (session.canManage && managed.isFetching.value),
)
const controlsDisabled = computed(() => actions.blocked.value || stale.value || !session.canManage)
const pauseVisible = ref(false)
const pauseDuration = ref('15')
const baseline = ref<Schedule | null>(null)
const draft = reactive<Schedule>({ opening_time: '', closing_time: '' })
const tried = ref(false)
const formErrors = computed(() => (tried.value ? scheduleErrors(draft) : {}))
const dirty = computed(
  () => baseline.value !== null && Object.keys(schedulePatch(baseline.value, draft)).length > 0,
)
const scheduleHeading = ref<HTMLElement | null>(null)

const coordinatesLoaded = ref(false)
const coordinatesBaseline = ref<PlaceCoordinates>(null)
const coordinatesDraft = reactive<CoordinatesDraft>({ latitude: '', longitude: '' })
const coordinatesTried = ref(false)
const coordinatesHeading = ref<HTMLElement | null>(null)
const mapVisible = ref(false)
const parsedCoordinates = computed(() => parseCoordinatesDraft(coordinatesDraft))
const mapCoordinates = computed(() =>
  parsedCoordinates.value.ok ? parsedCoordinates.value.value : coordinatesBaseline.value,
)
const coordinatesErrors = computed(() =>
  coordinatesTried.value && !parsedCoordinates.value.ok ? parsedCoordinates.value.errors : {},
)
const coordinatesDirty = computed(() => {
  if (!coordinatesLoaded.value) return false
  if (!coordinatesDraft.latitude.trim() && !coordinatesDraft.longitude.trim()) {
    return coordinatesBaseline.value !== null
  }
  if (!parsedCoordinates.value.ok) return true
  return !coordinatesEqual(coordinatesBaseline.value, parsedCoordinates.value.value)
})
const hasUnsavedChanges = computed(() => dirty.value || coordinatesDirty.value)

const leaveVisible = ref(false)
let resolveLeave: ((leave: boolean) => void) | undefined

function resetSchedule(schedule = managed.data.value) {
  if (!schedule) return
  baseline.value = { opening_time: schedule.opening_time, closing_time: schedule.closing_time }
  Object.assign(draft, baseline.value)
  tried.value = false
  actions.conflict.value = null
}

function resetCoordinates(data = managed.data.value) {
  if (!data) return
  coordinatesLoaded.value = true
  coordinatesBaseline.value = data.coordinates
  Object.assign(coordinatesDraft, coordinatesToDraft(data.coordinates))
  coordinatesTried.value = false
  actions.coordinatesConflict.value = null
}

watch(
  () => [managed.data.value, actions.pending.value, actions.busy.value] as const,
  ([data, pending, busy]) => {
    if (!data) return
    if (
      !actions.conflict.value &&
      (!dirty.value ||
        (!pending &&
          !busy &&
          data.opening_time === draft.opening_time &&
          data.closing_time === draft.closing_time))
    )
      resetSchedule(data)
    if (
      !actions.coordinatesConflict.value &&
      (!coordinatesDirty.value ||
        (!pending &&
          !busy &&
          parsedCoordinates.value.ok &&
          coordinatesEqual(data.coordinates, parsedCoordinates.value.value)))
    )
      resetCoordinates(data)
  },
  { immediate: true },
)
watch(
  () => session.canManage,
  (allowed) => {
    if (allowed) return
    baseline.value = null
    Object.assign(draft, { opening_time: '', closing_time: '' })
    coordinatesLoaded.value = false
    coordinatesBaseline.value = null
    Object.assign(coordinatesDraft, { latitude: '', longitude: '' })
    coordinatesTried.value = false
    mapVisible.value = false
    pauseVisible.value = false
    answerLeave(true)
  },
)
async function refresh() {
  if (actions.checking.value || actions.busy.value) return
  await Promise.all([place.refetch(), ...(session.canManage ? [managed.refetch()] : [])])
}
async function saveSchedule() {
  tried.value = true
  if (!baseline.value || controlsDisabled.value) return
  const errors = scheduleErrors(draft)
  if (Object.keys(errors).length) {
    await nextTick()
    document.getElementById(errors.opening_time ? 'opening-time' : 'closing-time')?.focus()
    return
  }
  const result = await actions.saveSchedule(baseline.value, { ...draft })
  if (result) {
    resetSchedule(result)
    await nextTick()
    scheduleHeading.value?.focus()
  }
}
function keepDraft() {
  const current = actions.conflict.value
  if (!current || !baseline.value) return
  const changes = schedulePatch(baseline.value, draft)
  resetSchedule(current)
  Object.assign(draft, changes)
}
function applyMapCoordinates(coordinates: NonNullable<PlaceCoordinates>) {
  if (!session.canManage || !coordinatesLoaded.value || actions.blocked.value) return
  Object.assign(coordinatesDraft, coordinatesToDraft(coordinates))
  coordinatesTried.value = false
}
async function saveCoordinates() {
  coordinatesTried.value = true
  if (!coordinatesLoaded.value || controlsDisabled.value) return
  const parsed = parsedCoordinates.value
  if (!parsed.ok) {
    await nextTick()
    document.getElementById(parsed.errors.latitude ? 'place-latitude' : 'place-longitude')?.focus()
    return
  }
  const result = await actions.saveCoordinates(coordinatesBaseline.value, parsed.value)
  if (result) {
    resetCoordinates(result)
    await nextTick()
    coordinatesHeading.value?.focus()
  }
}
async function clearCoordinates() {
  if (!coordinatesLoaded.value || controlsDisabled.value || coordinatesBaseline.value === null)
    return
  coordinatesTried.value = false
  coordinatesDraft.latitude = ''
  coordinatesDraft.longitude = ''
  const result = await actions.saveCoordinates(coordinatesBaseline.value, null)
  if (result) {
    resetCoordinates(result)
    await nextTick()
    coordinatesHeading.value?.focus()
  }
}
function keepCoordinatesDraft() {
  const current = actions.coordinatesConflict.value
  if (!current || !coordinatesLoaded.value) return
  coordinatesBaseline.value = current.coordinates
  actions.coordinatesConflict.value = null
  if (!coordinatesDirty.value) {
    resetCoordinates(current)
    actions.message.value = 'На сервере уже сохранены эти координаты.'
  }
}
async function confirmPause() {
  if (controlsDisabled.value) return
  pauseVisible.value = false
  await actions.pause(pauseDuration.value === '' ? null : Number(pauseDuration.value))
}
function answerLeave(leave: boolean) {
  leaveVisible.value = false
  resolveLeave?.(leave)
  resolveLeave = undefined
}
onBeforeRouteLeave(() => {
  if (!hasUnsavedChanges.value || !session.canManage) return true
  if (resolveLeave) return false
  leaveVisible.value = true
  return new Promise<boolean>((resolve) => {
    resolveLeave = resolve
  })
})
const beforeUnload = (event: BeforeUnloadEvent) => {
  if (!hasUnsavedChanges.value || !session.canManage) return
  event.preventDefault()
  event.returnValue = ''
}
window.addEventListener('beforeunload', beforeUnload)
onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', beforeUnload)
  answerLeave(true)
})
const dialogPt = {
  mask: { class: 'dialog-mask' },
  header: { class: 'dialog-header' },
  title: { class: 'dialog-title' },
  content: { class: 'dialog-content' },
  pcCloseButton: { root: { class: 'icon-button' } },
}
</script>

<template>
  <header class="page-heading">
    <div>
      <h1>Ваша точка</h1>
    </div>
    <button
      class="button secondary"
      :disabled="refreshing || actions.busy.value || actions.checking.value"
      @click="refresh"
    >
      {{ refreshing ? 'Обновляем…' : 'Обновить' }}
    </button>
  </header>
  <div v-if="statusError" class="notice danger" role="alert">
    {{ errorMessage(statusError, 'place') }}
  </div>
  <section v-if="displayPlace" class="place-card surface">
    <div class="place-illustration">
      <img
        v-if="placePhotoUrl && !placePhotoFailed"
        :src="placePhotoUrl"
        :alt="`Фотография точки ${displayPlace.name}`"
        class="place-cover"
        @error="placePhotoFailed = true"
      />
      <Store v-else :size="64" :stroke-width="1.3" aria-hidden="true" />
    </div>
    <div class="place-card-content">
      <span
        class="badge"
        :class="stale ? 'neutral' : displayPlace.status === 'OPEN' ? 'success' : 'warning'"
      >
        {{ stale ? 'Статус требует обновления' : placeStatusLabels[displayPlace.status] }}
      </span>
      <h2>{{ displayPlace.name }}</h2>
      <p class="detail-line">
        <MapPin :size="20" aria-hidden="true" />{{
          place.data.value?.address ||
          (place.error.value ? 'Адрес пока недоступен' : 'Загружаем адрес…')
        }}
      </p>
      <p class="detail-line numeric">
        <Compass :size="20" aria-hidden="true" /><span
          :class="{ muted: !displayPlace.coordinates }"
          >{{ formatCoordinatesLabel(displayPlace.coordinates) }}</span
        >
      </p>
      <p class="detail-line">
        <Clock :size="20" aria-hidden="true" />Ежедневно
        {{ displayPlace.opening_time.slice(0, 5) }}–{{ displayPlace.closing_time.slice(0, 5) }}
      </p>
      <p class="muted">Местное время точки · Уфа (UTC+5)</p>
      <p v-if="displayPlace.status === 'PAUSED'">
        {{
          displayPlace.paused_until
            ? `Пауза до ${formatTime(displayPlace.paused_until)}`
            : 'Пауза до конца интервала приёма или возобновления вручную'
        }}
      </p>
      <div class="notice neutral">
        Текущие заказы продолжаем готовить и выдавать при любом статусе точки.
      </div>
    </div>
  </section>
  <div v-else-if="!statusError" class="skeleton surface" aria-label="Загружаем точку" />

  <div v-if="session.canManage" class="place-management">
    <p v-if="actions.message.value" class="notice success" role="status" aria-live="polite">
      {{ actions.message.value }}
    </p>
    <p v-if="actions.failure.value" class="notice danger" role="alert">
      {{ actions.failure.value }}
    </p>
    <section v-if="actions.pending.value" class="notice warning" aria-live="polite">
      <strong>{{
        actions.busy.value ? 'Изменение выполняется' : 'Результат изменения уточняется'
      }}</strong>
      <p>
        Повторно отправлять команду не нужно. Проверяем состояние точки; кухня остаётся доступна.
      </p>
      <template v-if="!actions.busy.value">
        <button
          class="button secondary"
          :disabled="actions.checking.value || !online"
          @click="actions.verify(3)"
        >
          {{ actions.checking.value ? 'Проверяем…' : 'Проверить состояние' }}
        </button>
        <button
          v-if="actions.verificationCount.value >= 3"
          class="button secondary"
          :disabled="actions.checking.value || !online || now - actions.lastVerified.value > 30_000"
          @click="actions.acknowledge()"
        >
          Продолжить с текущими данными
        </button>
      </template>
    </section>
    <p v-if="stale && managed.data.value" class="notice warning">
      Обновите состояние точки перед изменением приёма, графика или координат.
    </p>
    <section class="surface management-block" aria-labelledby="reception-heading">
      <h2 id="reception-heading">Приём заказов</h2>
      <p class="muted">Пауза влияет только на новые заказы.</p>
      <template v-if="managed.data.value">
        <button
          v-if="managed.data.value.status === 'OPEN'"
          class="button secondary"
          :disabled="controlsDisabled"
          @click="pauseVisible = true"
        >
          Приостановить приём
        </button>
        <button
          v-else-if="managed.data.value.status === 'PAUSED'"
          class="button primary"
          :disabled="controlsDisabled"
          @click="actions.resume()"
        >
          Возобновить приём
        </button>
        <p v-else class="notice neutral">
          {{
            managed.data.value.status === 'CLOSING_SOON'
              ? 'До закрытия меньше 15 минут. Новые заказы не принимаются.'
              : 'Сейчас точка закрыта по графику.'
          }}
        </p>
      </template>
      <p v-else class="muted">Управление станет доступно после загрузки состояния точки.</p>
    </section>
    <section class="surface management-block" aria-labelledby="schedule-heading">
      <h2 id="schedule-heading" ref="scheduleHeading" tabindex="-1">График работы</h2>
      <p id="schedule-hint" class="muted">
        Ежедневно, время точки — Уфа (UTC+5). Изменения вступают в силу сразу.
      </p>
      <form v-if="baseline" class="schedule-form" novalidate @submit.prevent="saveSchedule">
        <div class="schedule-fields">
          <div class="field">
            <label for="opening-time">Открытие</label>
            <input
              id="opening-time"
              v-model="draft.opening_time"
              type="time"
              class="input"
              :disabled="actions.blocked.value"
              :aria-invalid="!!formErrors.opening_time"
              aria-describedby="schedule-hint opening-error"
              required
            />
            <span id="opening-error" class="field-error">{{ formErrors.opening_time }}</span>
          </div>
          <div class="field">
            <label for="closing-time">Закрытие</label>
            <input
              id="closing-time"
              v-model="draft.closing_time"
              type="time"
              class="input"
              :disabled="actions.blocked.value"
              :aria-invalid="!!formErrors.closing_time"
              aria-describedby="schedule-hint closing-error"
              required
            />
            <span id="closing-error" class="field-error">{{ formErrors.closing_time }}</span>
          </div>
        </div>
        <div v-if="actions.conflict.value" class="notice warning" role="alert">
          <p>
            Сейчас на сервере: {{ actions.conflict.value.opening_time }}–{{
              actions.conflict.value.closing_time
            }}. Введённые часы сохранены в форме.
          </p>
          <div class="schedule-actions">
            <button
              type="button"
              class="button secondary"
              @click="resetSchedule(actions.conflict.value!)"
            >
              Использовать текущий график
            </button>
            <button type="button" class="button secondary" @click="keepDraft">
              Оставить мои изменения
            </button>
          </div>
          <p class="small-label">После выбора проверьте часы и сохраните график заново.</p>
        </div>
        <p class="small-label">
          Время закрытия должно быть позже открытия. Действующая пауза может закончиться при смене
          графика.
        </p>
        <div class="schedule-actions">
          <button
            type="submit"
            class="button primary"
            :disabled="!dirty || controlsDisabled || !!actions.conflict.value"
          >
            {{ actions.busy.value ? 'Сохраняем…' : 'Сохранить график' }}
          </button>
          <button
            type="button"
            class="button secondary"
            :disabled="!dirty || actions.blocked.value"
            @click="resetSchedule()"
          >
            Отменить
          </button>
        </div>
      </form>
      <p v-else class="muted">Загружаем график работы…</p>
    </section>

    <section class="surface management-block" aria-labelledby="coordinates-heading">
      <h2 id="coordinates-heading" ref="coordinatesHeading" tabindex="-1">Координаты точки</h2>
      <p id="coordinates-hint" class="muted">
        Выберите место на карте или введите координаты вручную.
      </p>
      <form
        v-if="coordinatesLoaded"
        class="schedule-form"
        novalidate
        @submit.prevent="saveCoordinates"
      >
        <button
          type="button"
          class="button secondary coordinates-map-button"
          aria-haspopup="dialog"
          :disabled="actions.blocked.value"
          @click="mapVisible = true"
        >
          <MapPin :size="18" aria-hidden="true" />Выбрать на карте
        </button>
        <div class="schedule-fields">
          <div class="field">
            <label for="place-latitude">Широта</label>
            <input
              id="place-latitude"
              v-model="coordinatesDraft.latitude"
              type="text"
              inputmode="decimal"
              autocomplete="off"
              placeholder="54.735147"
              class="input numeric"
              :disabled="actions.blocked.value"
              :aria-invalid="!!coordinatesErrors.latitude"
              aria-describedby="coordinates-hint coordinates-range-hint latitude-error"
            />
            <span id="latitude-error" class="field-error">{{ coordinatesErrors.latitude }}</span>
          </div>
          <div class="field">
            <label for="place-longitude">Долгота</label>
            <input
              id="place-longitude"
              v-model="coordinatesDraft.longitude"
              type="text"
              inputmode="decimal"
              autocomplete="off"
              placeholder="55.958727"
              class="input numeric"
              :disabled="actions.blocked.value"
              :aria-invalid="!!coordinatesErrors.longitude"
              aria-describedby="coordinates-hint coordinates-range-hint longitude-error"
            />
            <span id="longitude-error" class="field-error">{{ coordinatesErrors.longitude }}</span>
          </div>
        </div>
        <p id="coordinates-range-hint" class="small-label">
          До 6 знаков после запятой. Широта от −90 до 90, долгота от −180 до 180.
        </p>
        <div v-if="actions.coordinatesConflict.value" class="notice warning" role="alert">
          <p>
            Сейчас на сервере:
            {{ formatCoordinatesLabel(actions.coordinatesConflict.value.coordinates) }}. Введённые
            координаты сохранены в форме.
          </p>
          <div class="schedule-actions">
            <button
              type="button"
              class="button secondary"
              @click="resetCoordinates(actions.coordinatesConflict.value!)"
            >
              Использовать текущие координаты
            </button>
            <button type="button" class="button secondary" @click="keepCoordinatesDraft">
              Оставить мои значения
            </button>
          </div>
          <p class="small-label">После выбора проверьте координаты и сохраните их заново.</p>
        </div>
        <div class="schedule-actions">
          <button
            type="submit"
            class="button primary"
            :disabled="!coordinatesDirty || controlsDisabled || !!actions.coordinatesConflict.value"
          >
            {{ actions.busy.value ? 'Сохраняем…' : 'Сохранить координаты' }}
          </button>
          <button
            v-if="coordinatesBaseline !== null"
            type="button"
            class="button secondary"
            :disabled="controlsDisabled || !!actions.coordinatesConflict.value"
            @click="clearCoordinates"
          >
            Сбросить координаты
          </button>
          <button
            type="button"
            class="button secondary"
            :disabled="!coordinatesDirty || actions.blocked.value"
            @click="resetCoordinates()"
          >
            Отменить
          </button>
        </div>
      </form>
      <p v-else class="muted">Загружаем координаты точки…</p>
    </section>

    <PhotoUploader
      v-if="managed.data.value"
      title="Фотография точки"
      description="Обложка витрины для клиентов. Доступна для обновления в любой момент, в том числе когда точка закрыта."
      :photo="managed.data.value.photo"
      :busy="actions.photoBusy.value"
      :disabled="!online || !session.canManage"
      :error="actions.photoError.value"
      :notice="actions.photoNotice.value"
      :alt="`Обложка точки ${managed.data.value.name}`"
      @upload="actions.uploadPhoto"
      @remove="actions.removePhoto"
    >
      <template #fallback>
        <Store :size="36" :stroke-width="1.4" aria-hidden="true" />
      </template>
    </PhotoUploader>
  </div>
  <PlaceMapDialog
    v-if="session.canManage"
    v-model:visible="mapVisible"
    :initial="mapCoordinates"
    :address="place.data.value?.address"
    @select="applyMapCoordinates"
  />
  <Dialog
    :visible="pauseVisible"
    modal
    class="cancel-dialog"
    header="Приостановить приём заказов?"
    :draggable="false"
    :pt="dialogPt"
    @update:visible="pauseVisible = $event"
  >
    <form class="cancel-form" @submit.prevent="confirmPause">
      <p>Новые заказы временно не поступают. Текущие заказы остаются в работе.</p>
      <div class="field">
        <label for="pause-duration">Длительность паузы</label>
        <select
          id="pause-duration"
          v-model="pauseDuration"
          class="input"
          aria-describedby="pause-hint"
        >
          <option value="15">15 минут</option>
          <option value="30">30 минут</option>
          <option value="60">60 минут</option>
          <option value="">Без срока</option>
        </select>
        <span id="pause-hint" class="small-label"
          >Пауза действует в пределах текущего интервала приёма и не переносится на следующий
          день.</span
        >
      </div>
      <div class="dialog-actions">
        <button type="button" class="button secondary" @click="pauseVisible = false">
          Оставить приём открытым
        </button>
        <button type="submit" class="button primary" :disabled="controlsDisabled">
          Приостановить приём
        </button>
      </div>
    </form>
  </Dialog>
  <Dialog
    :visible="leaveVisible"
    modal
    class="cancel-dialog"
    header="Уйти без сохранения изменений?"
    :draggable="false"
    :pt="dialogPt"
    @update:visible="!$event && answerLeave(false)"
  >
    <p>Несохранённые изменения точки будут потеряны. Отправленные команды продолжат выполняться.</p>
    <div class="dialog-actions">
      <button class="button secondary" @click="answerLeave(false)">Остаться</button>
      <button class="button danger" @click="answerLeave(true)">Уйти без сохранения</button>
    </div>
  </Dialog>
</template>

<style scoped>
.place-management {
  display: grid;
  gap: 20px;
  max-width: 1000px;
  margin-top: 24px;
}
.place-illustration {
  overflow: hidden;
}
.place-cover {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.management-block {
  display: grid;
  justify-items: start;
  gap: 16px;
  padding: 24px;
  min-width: 0;
}
.management-block > h2 {
  font-size: 22px;
  line-height: 30px;
}
.schedule-form {
  display: grid;
  gap: 20px;
  width: 100%;
  max-width: 720px;
}
.schedule-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px;
}
.schedule-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}
.coordinates-map-button {
  justify-self: start;
}
.schedule-fields .field-error:empty {
  display: none;
}
.management-block .notice,
.management-block .muted {
  width: 100%;
}
.schedule-fields .input {
  min-width: 0;
  max-width: 100%;
}
.place-management > .notice + .notice {
  margin-top: 0;
}
.notice > .button + .button {
  margin-left: 8px;
}
.notice .schedule-actions {
  margin-top: 12px;
}
.notice .schedule-actions .button {
  margin-top: 0;
}
@media (max-width: 479px) {
  .management-block {
    padding: 20px;
  }
  .schedule-fields {
    grid-template-columns: minmax(0, 1fr);
    gap: 16px;
  }
  .schedule-actions {
    flex-direction: column;
  }
  .schedule-actions .button,
  .coordinates-map-button {
    width: 100%;
  }
  .notice > .button + .button {
    margin-left: 0;
  }
}
</style>
