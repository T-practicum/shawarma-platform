<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import Dialog from 'primevue/dialog'
import { Ban, Check, Copy, Plus, Search, TicketPercent } from '@lucide/vue'
import { useSessionStore } from '../auth/session'
import { useClock } from '../../app/query'
import { errorMessage } from '../../shared/api/errors'
import { formatDateTime } from '../../shared/lib/format'
import type { PlacePromoCode } from '../../shared/api/models'
import PromoFeedback from './PromoFeedback.vue'
import {
  formatPromoDiscount,
  formatPromoUsage,
  formatPromoValidity,
  getPromoStatus,
  promoStatusBadgeClass,
  promoStatusLabel,
} from './promoForm'
import { usePromos } from './usePromos'
import { usePromoActions } from './usePromoActions'

const session = useSessionStore()
const route = useRoute()
const router = useRouter()
const promos = usePromos()
const actions = usePromoActions()
const { now, online } = useClock()

const disableTarget = ref<PlacePromoCode | null>(null)
const copiedId = ref<number | null>(null)
let copyTimer: ReturnType<typeof setTimeout> | undefined

const dialogPt = {
  mask: { class: 'dialog-mask' },
  header: { class: 'dialog-header' },
  title: { class: 'dialog-title', style: { minWidth: '0', overflowWrap: 'anywhere' } },
  content: { class: 'dialog-content' },
  pcCloseButton: { root: { class: 'icon-button' } },
}

const search = computed({
  get: () => (typeof route.query.q === 'string' ? route.query.q : ''),
  set: (value: string) => {
    void router.replace({ query: { ...route.query, q: value || undefined } })
  },
})

type StatusFilter = 'all' | 'active' | 'scheduled' | 'ended'
const statusFilter = computed<StatusFilter>({
  get: () => {
    const raw = String(route.query.status ?? '')
    return raw === 'active' || raw === 'scheduled' || raw === 'ended' ? raw : 'all'
  },
  set: (value: StatusFilter) => {
    void router.replace({
      query: { ...route.query, status: value === 'all' ? undefined : value },
    })
  },
})

function clearFilters() {
  void router.replace({ query: { ...route.query, q: undefined, status: undefined } })
}

const decorated = computed(() =>
  promos.items.value.map((promo) => ({
    promo,
    status: getPromoStatus(promo, now.value),
  })),
)

const counts = computed(() => {
  let active = 0
  let scheduled = 0
  let ended = 0
  for (const entry of decorated.value) {
    if (entry.status === 'ACTIVE') active += 1
    else if (entry.status === 'SCHEDULED') scheduled += 1
    else ended += 1
  }
  return { all: decorated.value.length, active, scheduled, ended }
})

const visible = computed(() => {
  const needle = search.value.trim().toLocaleLowerCase('ru')
  return decorated.value.filter(({ promo, status }) => {
    if (statusFilter.value === 'active' && status !== 'ACTIVE') return false
    if (statusFilter.value === 'scheduled' && status !== 'SCHEDULED') return false
    if (statusFilter.value === 'ended' && (status === 'ACTIVE' || status === 'SCHEDULED')) {
      return false
    }
    if (!needle) return true
    return (
      promo.code.toLocaleLowerCase('ru').includes(needle) ||
      (promo.user_id !== null && String(promo.user_id).includes(needle))
    )
  })
})

const stale = computed(
  () =>
    !online.value ||
    promos.isError.value ||
    !promos.dataUpdatedAt.value ||
    now.value - promos.dataUpdatedAt.value > 60_000,
)

const disablePending = computed(() =>
  actions.state.pending.find((command) => command.kind === 'disable'),
)

async function copyCode(promo: PlacePromoCode) {
  try {
    await navigator.clipboard?.writeText(promo.code)
    copiedId.value = promo.promo_code_id
    clearTimeout(copyTimer)
    copyTimer = setTimeout(() => {
      if (copiedId.value === promo.promo_code_id) copiedId.value = null
    }, 1800)
  } catch {
    /* Clipboard access can be denied in headless or restricted contexts. */
  }
}

async function confirmDisable() {
  const target = disableTarget.value
  if (!target) return
  disableTarget.value = null
  await actions.disable(target)
}

onBeforeRouteLeave(() => {
  actions.state.listScroll = window.scrollY
})

onMounted(async () => {
  await nextTick()
  requestAnimationFrame(() => window.scrollTo({ top: actions.state.listScroll }))
})
</script>

<template>
  <template v-if="session.canManage">
    <header class="page-heading">
      <div>
        <p class="eyebrow">АКЦИИ ТОЧКИ</p>
        <h1>Промокоды</h1>
        <p class="muted">Выпуск скидок и управление действующими кодами точки.</p>
      </div>
      <RouterLink class="button primary" :to="{ path: '/promos/new', query: route.query }"
        ><Plus :size="20" />Создать промокод</RouterLink
      >
    </header>

    <PromoFeedback :actions="actions" :command="disablePending" />

    <div v-if="actions.state.pending.length" class="notice warning pending-list">
      <strong>Есть действия с неподтверждённым результатом</strong>
      <template v-for="command in actions.state.pending" :key="command.key">
        <RouterLink
          v-if="command.kind === 'create'"
          :to="{ path: '/promos/new', query: route.query }"
        >
          Проверить выпуск промокода «{{ command.code }}»
        </RouterLink>
        <span v-else>Ожидается проверка отключения промокода «{{ command.code }}»</span>
      </template>
    </div>

    <div class="promo-tabs" role="tablist" aria-label="Фильтр по статусу промокодов">
      <button
        type="button"
        role="tab"
        :aria-selected="statusFilter === 'all'"
        :class="{ selected: statusFilter === 'all' }"
        @click="statusFilter = 'all'"
      >
        <span>Все</span>
        <span class="tab-count numeric">{{ counts.all }}</span>
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="statusFilter === 'active'"
        :class="{ selected: statusFilter === 'active' }"
        @click="statusFilter = 'active'"
      >
        <span>Активные</span>
        <span class="tab-count numeric">{{ counts.active }}</span>
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="statusFilter === 'scheduled'"
        :class="{ selected: statusFilter === 'scheduled' }"
        @click="statusFilter = 'scheduled'"
      >
        <span>Запланированные</span>
        <span class="tab-count numeric">{{ counts.scheduled }}</span>
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="statusFilter === 'ended'"
        :class="{ selected: statusFilter === 'ended' }"
        @click="statusFilter = 'ended'"
      >
        <span>Завершённые</span>
        <span class="tab-count numeric">{{ counts.ended }}</span>
      </button>
    </div>

    <section class="surface promo-toolbar" aria-label="Поиск промокодов">
      <div class="field search-field">
        <label for="promo-search"><Search :size="18" />Код или ID клиента</label>
        <input
          id="promo-search"
          v-model="search"
          class="input"
          type="search"
          placeholder="Например: SHAWARMA10 или 42"
          autocomplete="off"
        />
      </div>
      <button
        class="button secondary"
        type="button"
        :disabled="promos.isFetching.value || !online"
        @click="promos.refetch()"
      >
        {{ promos.isFetching.value ? 'Обновляем…' : 'Обновить' }}
      </button>
    </section>

    <p v-if="promos.isError.value" class="notice danger" role="alert">
      {{ errorMessage(promos.error.value, 'promo') }}
    </p>
    <p v-if="promos.data.value && stale" class="notice warning" role="status">
      Список может быть устаревшим. Обновите данные перед выпуском или отключением кода.
    </p>

    <div
      v-if="promos.isPending.value"
      class="surface skeleton"
      aria-label="Загружаем промокоды"
    />

    <template v-else-if="promos.data.value">
      <p class="small-label promo-count" role="status">
        Показано {{ visible.length }} из {{ promos.items.value.length }}
        {{ promos.hasNextPage.value ? 'загруженных промокодов' : 'промокодов' }}
      </p>

      <div v-if="visible.length" class="surface promo-list">
        <article v-for="{ promo, status } in visible" :key="promo.promo_code_id" class="promo-row">
          <div class="promo-main">
            <div class="promo-title-line">
              <strong class="promo-code numeric">{{ promo.code }}</strong>
              <button
                type="button"
                class="copy-button"
                :aria-label="`Скопировать код ${promo.code}`"
                @click="copyCode(promo)"
              >
                <Check v-if="copiedId === promo.promo_code_id" :size="15" />
                <Copy v-else :size="15" />
                <span>{{ copiedId === promo.promo_code_id ? 'Скопировано' : 'Копировать' }}</span>
              </button>
              <span class="badge" :class="promoStatusBadgeClass(status)">{{
                promoStatusLabel(status)
              }}</span>
            </div>

            <div class="promo-meta">
              <span>{{
                promo.user_id !== null ? `Для клиента #${promo.user_id}` : 'Для всех клиентов'
              }}</span>
              <span class="numeric">{{ formatPromoUsage(promo) }}</span>
              <span>{{ formatPromoValidity(promo) }}</span>
            </div>

            <div class="promo-dates small-label">
              <span>Создан {{ formatDateTime(promo.created_at) }}</span>
              <span v-if="promo.disabled_at">
                · Отключён {{ formatDateTime(promo.disabled_at) }}
              </span>
            </div>
          </div>

          <div class="promo-discount numeric">{{ formatPromoDiscount(promo) }}</div>

          <div class="promo-actions">
            <button
              v-if="promo.disabled_at === null"
              type="button"
              class="button secondary promo-disable"
              :disabled="!!actions.state.busyKey || !!actions.state.checkingKey || !online"
              :aria-label="`Отключить промокод ${promo.code}`"
              @click="disableTarget = promo"
            >
              <Ban :size="17" />
              <span>Отключить</span>
            </button>
            <span v-else class="small-label promo-disabled-note">Отключён</span>
          </div>
        </article>
      </div>

      <section v-else class="surface promo-empty">
        <TicketPercent :size="36" />
        <template v-if="!promos.items.value.length">
          <h2>Промокодов пока нет</h2>
          <p class="muted">
            Выпустите первый промокод для точки — со скидкой в процентах или рублях.
          </p>
          <RouterLink class="button primary" :to="{ path: '/promos/new', query: route.query }"
            ><Plus :size="20" />Создать промокод</RouterLink
          >
        </template>
        <template v-else>
          <h2>Ничего не найдено</h2>
          <p class="muted">Попробуйте изменить поиск или переключить вкладку статуса.</p>
          <button
            v-if="search || statusFilter !== 'all'"
            type="button"
            class="button secondary"
            @click="clearFilters"
          >
            Сбросить поиск и фильтр
          </button>
        </template>
      </section>

      <div v-if="promos.hasNextPage.value" class="promo-pagination">
        <button
          type="button"
          class="button secondary"
          :disabled="promos.isFetchingNextPage.value || !online"
          @click="promos.fetchNextPage()"
        >
          {{ promos.isFetchingNextPage.value ? 'Загружаем…' : 'Показать ещё' }}
        </button>
      </div>
    </template>

    <Dialog
      :visible="!!disableTarget"
      modal
      header="Отключить промокод?"
      :pt="dialogPt"
      @update:visible="(value) => { if (!value) disableTarget = null }"
    >
      <p v-if="disableTarget">
        Промокод <strong class="numeric">{{ disableTarget.code }}</strong> перестанет действовать для
        новых заказов. Уже оформленные заказы сохранят скидку. Включить код обратно нельзя.
      </p>
      <div class="dialog-actions">
        <button type="button" class="button secondary" @click="disableTarget = null">Отмена</button>
        <button type="button" class="button danger" @click="confirmDisable">Отключить</button>
      </div>
    </Dialog>
  </template>
  <p v-else class="notice warning" role="status">
    Этот раздел доступен менеджеру точки.
  </p>
</template>

<style scoped>
.pending-list {
  display: grid;
  gap: 8px;
  margin-bottom: 20px;
}
.promo-tabs {
  display: inline-grid;
  grid-template-columns: repeat(4, minmax(0, auto));
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--color-border);
  border-radius: 16px;
  background: var(--color-surface);
  max-width: 100%;
  overflow-x: auto;
}
.promo-tabs button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-height: 44px;
  padding: 8px 16px;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: var(--color-text-secondary);
  font-weight: 500;
  white-space: nowrap;
  cursor: pointer;
}
.promo-tabs button.selected {
  background: var(--color-accent-soft);
  color: var(--color-text);
  font-weight: 600;
}
.promo-tabs button:hover:not(.selected) {
  background: var(--color-surface-subtle);
}
.tab-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 24px;
  height: 24px;
  padding: 0 7px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  color: var(--color-text-secondary);
  font-size: 13px;
  font-weight: 600;
}
.promo-toolbar {
  display: flex;
  align-items: end;
  flex-wrap: wrap;
  gap: 16px;
  padding: 24px;
  margin: 20px 0;
}
.search-field {
  flex: 1 1 260px;
}
.promo-toolbar label {
  display: flex;
  align-items: center;
  gap: 8px;
}
.promo-count {
  margin: 16px 0 8px;
}
.promo-list {
  overflow: hidden;
}
.promo-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 16px 24px;
  padding: 20px 24px;
}
.promo-row + .promo-row {
  border-top: 1px solid var(--color-border);
}
.promo-main {
  min-width: 0;
  display: grid;
  gap: 6px;
}
.promo-title-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
}
.promo-code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 17px;
  line-height: 24px;
  letter-spacing: 0.03em;
  padding: 2px 10px;
  border: 1px dashed var(--color-border-strong);
  border-radius: 8px;
  background: var(--color-surface-subtle);
  overflow-wrap: anywhere;
}
.copy-button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 32px;
  padding: 4px 10px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  color: var(--color-text-secondary);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}
.copy-button:hover {
  background: var(--color-surface-subtle);
  color: var(--color-text);
}
.promo-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;
  color: var(--color-text-secondary);
  font-size: 14px;
  line-height: 20px;
}
.promo-dates {
  color: var(--color-text-muted);
}
.promo-discount {
  font-size: 20px;
  line-height: 28px;
  font-weight: 700;
  color: var(--color-text);
  white-space: nowrap;
}
.promo-actions {
  display: flex;
  justify-content: flex-end;
  min-width: 128px;
}
.promo-disabled-note {
  color: var(--color-text-muted);
}
.promo-empty {
  display: grid;
  justify-items: center;
  gap: 16px;
  padding: 40px 24px;
  text-align: center;
}
.promo-pagination {
  display: flex;
  justify-content: center;
  margin-top: 20px;
}
@media (max-width: 767px) {
  .promo-tabs {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    width: 100%;
  }
  .promo-toolbar {
    padding: 20px;
    align-items: stretch;
  }
  .promo-toolbar > * {
    flex: 1 1 100%;
    width: 100%;
  }
  .promo-row {
    grid-template-columns: minmax(0, 1fr);
    padding: 20px;
    gap: 12px;
  }
  .promo-actions {
    justify-content: stretch;
  }
  .promo-disable {
    width: 100%;
  }
}
</style>
