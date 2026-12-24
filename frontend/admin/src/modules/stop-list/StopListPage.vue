<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { RefreshCw, Search, UtensilsCrossed } from '@lucide/vue'
import { useClock } from '../../app/query'
import { errorMessage } from '../../shared/api/errors'
import { stopListItemKey } from '../../shared/api/models'
import { formatTime } from '../../shared/lib/format'
import AvailabilityRow from './AvailabilityRow.vue'
import { filterStopList } from './stopList'
import { useStopList } from './useStopList'
import { findPosition, useStopListActions } from './useStopListActions'

const list = useStopList()
const { state, change, verify, acknowledge } = useStopListActions()
const { now, online } = useClock()
const search = ref('')
const unavailableOnly = ref(false)
const searchInput = ref<HTMLInputElement>()
const unavailableFilter = ref<HTMLButtonElement>()
const rows = ref<HTMLElement>()
const results = computed(() =>
  filterStopList(list.data.value ?? [], search.value, unavailableOnly.value),
)
const stale = computed(
  () =>
    list.isError.value ||
    !list.dataUpdatedAt.value ||
    now.value - list.dataUpdatedAt.value > 30_000,
)
const blocked = computed(() => state.busy || state.checking || !!state.pending || !online.value)
const connection = computed(() => {
  if (!online.value) return 'Нет связи'
  if (state.checking) return 'Проверяем изменение'
  if (state.busy) return 'Сохраняем изменение'
  if (state.pending) return 'Требуется проверка'
  if (list.isPending.value) return 'Загружаем стоп-лист'
  return stale.value ? 'Данные требуют обновления' : 'Автообновление включено'
})
const pendingName = computed(() => {
  if (!state.pending) return ''
  const position = findPosition(list.data.value ?? [], state.pending)
  if (position) return `«${position.name}»`
  return `${state.pending.type === 'MENU_ITEM' ? 'Блюдо' : 'Модификатор'} № ${state.pending.id}`
})
const rowState = computed(() => ({
  disabled: blocked.value || stale.value,
  saving: state.busy,
  pendingKey: state.pending && stopListItemKey(state.pending),
  failureKey: state.failureTarget && stopListItemKey(state.failureTarget),
  failure: state.failure,
}))
const showFailure = computed(
  () =>
    state.failure &&
    (!state.failureTarget || !findPosition(results.value.visible, state.failureTarget)),
)
const loadError = computed(() =>
  list.isError.value ? errorMessage(list.error.value, 'stop-list') : '',
)

watch(
  () => state.message,
  (message, _, onCleanup) => {
    if (!message) return
    const timer = setTimeout(() => {
      state.message = ''
    }, 5000)
    onCleanup(() => clearTimeout(timer))
  },
)
watch([search, unavailableOnly], () => {
  state.message = ''
})

async function refresh() {
  const { failure, failureTarget } = state
  const result = await list.refetch()
  if (result.isSuccess && state.failure === failure && state.failureTarget === failureTarget) {
    state.failure = ''
    state.failureTarget = null
  }
}

function resetSearch() {
  search.value = ''
  searchInput.value?.focus()
}

// Keep focus on the next surviving row when a confirmed change removes the current one.
watch(results, async () => {
  const active = document.activeElement
  if (!(active instanceof HTMLButtonElement) || !rows.value?.contains(active)) return
  const switches = Array.from(rows.value.querySelectorAll<HTMLButtonElement>('[role="switch"]'))
  const index = switches.indexOf(active)
  if (index < 0) return
  await nextTick()
  if (active.isConnected || document.activeElement !== document.body) return
  const next = switches.slice(index + 1).find((button) => button.isConnected)
  const previous = switches
    .slice(0, index)
    .reverse()
    .find((button) => button.isConnected)
  const fallback = unavailableOnly.value ? unavailableFilter.value : searchInput.value
  const target = next ?? previous ?? fallback
  target?.focus()
})
</script>

<template>
  <header class="page-heading">
    <div>
      <h1>Стоп-лист</h1>
      <p class="muted">Управляйте доступностью блюд, добавок и исключений</p>
    </div>
    <div class="queue-toolbar">
      <div class="freshness">
        <span
          class="connection-label"
          :class="{
            'warning-text': !online || (stale && !list.isPending.value),
            'success-text': !blocked && !stale,
          }"
        >
          <span class="status-dot" />{{ connection }}
        </span>
        <span v-if="list.dataUpdatedAt.value" class="small-label">
          Обновлено в {{ formatTime(new Date(list.dataUpdatedAt.value).toISOString()) }}
        </span>
      </div>
      <button
        class="button secondary refresh-button"
        type="button"
        :disabled="list.isFetching.value || blocked"
        @click="refresh"
      >
        <RefreshCw :size="18" :class="{ spinning: list.isFetching.value }" aria-hidden="true" />
        {{ list.isFetching.value ? 'Обновляем…' : 'Обновить' }}
      </button>
    </div>
  </header>

  <div v-if="state.pending && !state.busy" class="notice warning" role="status">
    <strong>Результат изменения требует проверки</strong>
    <p>
      {{ pendingName }} · запрошено «{{ state.pending.is_available ? 'Доступно' : 'Недоступно' }}».
      Сервер мог сохранить изменение. Повторно его не отправляем.
    </p>
    <p v-if="state.canAcknowledge">
      Доступность пока не изменилась. Позднее подтверждение ещё возможно.
    </p>
    <div class="recovery-actions">
      <button
        class="button secondary"
        type="button"
        :disabled="state.checking || !online"
        @click="verify()"
      >
        {{ state.checking ? 'Проверяем…' : 'Проверить ещё раз' }}
      </button>
      <button
        v-if="state.canAcknowledge"
        class="button secondary"
        type="button"
        :disabled="state.checking || !online || stale"
        @click="acknowledge()"
      >
        Продолжить с текущими данными
      </button>
    </div>
  </div>
  <p v-if="showFailure" class="notice danger" role="alert">{{ state.failure }}</p>
  <p v-if="loadError && loadError !== state.failure" class="notice danger" role="alert">
    {{ loadError }}
  </p>
  <p
    v-if="!online || (stale && list.data.value && !state.pending)"
    class="notice warning"
    role="status"
  >
    {{ !online ? 'Нет связи с сетью.' : 'Стоп-лист мог измениться.' }}
    Изменения будут доступны после обновления данных.
  </p>

  <div
    v-if="list.isPending.value && online && !state.pending"
    class="surface skeleton"
    role="status"
    aria-busy="true"
  >
    <span class="sr-only">Загружаем стоп-лист</span>
  </div>
  <template v-else-if="list.data.value">
    <section class="surface stop-tools" aria-label="Поиск и фильтр стоп-листа">
      <div class="field">
        <label for="stop-search"><Search :size="18" aria-hidden="true" />Поиск по стоп-листу</label>
        <input
          id="stop-search"
          ref="searchInput"
          v-model="search"
          class="input"
          type="search"
          autocomplete="off"
          placeholder="Блюдо, добавка или исключение"
        />
      </div>
      <div class="availability-filter" role="group" aria-label="Доступность">
        <button type="button" :aria-pressed="!unavailableOnly" @click="unavailableOnly = false">
          Все
        </button>
        <button
          ref="unavailableFilter"
          type="button"
          :aria-pressed="unavailableOnly"
          @click="unavailableOnly = true"
        >
          Недоступные <span class="filter-count numeric">{{ results.unavailableCount }}</span>
        </button>
      </div>
    </section>

    <p role="status" class="small-label summary">
      <span
        v-if="state.message && online && !stale && !state.pending && !state.failure"
        class="success-text"
        >{{ state.message }}</span
      >
      <template v-else
        >Блюда · {{ results.visible.length }} из {{ list.data.value.length }}</template
      >
    </p>
    <div v-if="results.visible.length" ref="rows" class="surface stop-list">
      <article
        v-for="dish in results.visible"
        :key="dish.id"
        class="dish-group"
        :aria-label="dish.name"
      >
        <AvailabilityRow :dish="dish" v-bind="rowState" @change="change" />
        <AvailabilityRow
          v-for="modifier in dish.modifiers"
          :key="modifier.id"
          :dish="dish"
          :modifier="modifier"
          v-bind="rowState"
          @change="change"
        />
      </article>
    </div>
    <section v-else-if="!list.isError.value" class="empty-state all-empty">
      <UtensilsCrossed :size="36" aria-hidden="true" />
      <template v-if="search.trim()">
        <h2>Ничего не найдено</h2>
        <button class="button secondary" type="button" @click="resetSearch">Сбросить поиск</button>
      </template>
      <h2 v-else-if="unavailableOnly">Недоступных позиций нет</h2>
      <h2 v-else>В меню пока нет активных блюд</h2>
    </section>
  </template>
</template>

<style scoped>
.stop-tools {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 20px;
  align-items: end;
  padding: 20px 24px;
}
.stop-tools label {
  display: flex;
  align-items: center;
  gap: 8px;
}
.availability-filter {
  display: flex;
  gap: 4px;
  padding: 3px;
  border: 1px solid var(--color-border);
  border-radius: 16px;
}
.availability-filter button {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  align-items: center;
  gap: 8px;
  min-height: 44px;
  padding: 8px 18px;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  color: var(--color-text-secondary);
  font-weight: 500;
  cursor: pointer;
}
.availability-filter button[aria-pressed='true'] {
  background: var(--color-accent-soft);
  color: var(--color-text);
  font-weight: 600;
}
.availability-filter button[aria-pressed='false']:hover {
  background: var(--color-surface-subtle);
}
.filter-count {
  min-width: 24px;
  padding: 1px 6px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  font-size: 14px;
  line-height: 20px;
}
.summary {
  margin: 16px 0 8px;
  overflow-wrap: anywhere;
}
.dish-group {
  padding-inline: 24px;
}
.dish-group:has(> :nth-child(2)) {
  padding-bottom: 16px;
}
.dish-group + .dish-group {
  border-top: 1px solid var(--color-border);
}
@media (max-width: 767px) {
  .stop-tools {
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
    padding: 16px;
  }
  .availability-filter button {
    flex: 1 1 auto;
    padding-inline: 8px;
  }
  .stop-list {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
    gap: 12px;
    border: 0;
    background: transparent;
  }
  .dish-group {
    padding-inline: 16px;
    border: 1px solid var(--color-border);
    border-radius: var(--radius-card);
    background: var(--color-surface);
  }
}
</style>
