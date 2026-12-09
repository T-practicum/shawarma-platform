<script setup lang="ts">
import { computed, nextTick, onMounted } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { Clock, Plus, Search, UtensilsCrossed } from '@lucide/vue'
import { useSessionStore } from '../auth/session'
import { useClock } from '../../app/query'
import { errorMessage } from '../../shared/api/errors'
import { formatMoney } from '../../shared/lib/format'
import type { MenuCategory, MenuItem } from '../../shared/api/models'
import CategoryIcon from './CategoryIcon.vue'
import MenuFeedback from './MenuFeedback.vue'
import { MENU_CATEGORIES, categoryLabel } from './menuForm'
import { useMenu } from './useMenu'
import { useMenuActions } from './useMenuActions'

const session = useSessionStore()
const route = useRoute()
const router = useRouter()
const menu = useMenu()
const actions = useMenuActions()
const { now, online } = useClock()

const search = computed({
  get: () => (typeof route.query.q === 'string' ? route.query.q : ''),
  set: (value: string) => {
    void router.replace({ query: { ...route.query, q: value || undefined } })
  },
})

const categoryFilter = computed<'ALL' | MenuCategory>({
  get: () => {
    const raw = String(route.query.category ?? '')
    return MENU_CATEGORIES.some((entry) => entry.value === raw) ? (raw as MenuCategory) : 'ALL'
  },
  set: (value: 'ALL' | MenuCategory) => {
    void router.replace({
      query: { ...route.query, category: value === 'ALL' ? undefined : value },
    })
  },
})

const scopeTab = computed<'active' | 'archived'>({
  get: () => (route.query.tab === 'archived' ? 'archived' : 'active'),
  set: (value: 'active' | 'archived') => {
    void router.replace({
      query: { ...route.query, tab: value === 'archived' ? 'archived' : undefined },
    })
  },
})

function clearFilters() {
  void router.replace({ query: { ...route.query, q: undefined, category: undefined } })
}

const activeItems = computed(() => (menu.data.value ?? []).filter((item) => !item.is_archived))
const archivedItems = computed(() => (menu.data.value ?? []).filter((item) => item.is_archived))
const scopedItems = computed(() =>
  scopeTab.value === 'archived' ? archivedItems.value : activeItems.value,
)

const visible = computed(() => {
  const needle = search.value.trim().toLocaleLowerCase('ru')
  return scopedItems.value.filter((item) => {
    if (categoryFilter.value !== 'ALL' && item.category !== categoryFilter.value) return false
    if (!needle) return true
    const inDish =
      item.name.toLocaleLowerCase('ru').includes(needle) ||
      (item.description ?? '').toLocaleLowerCase('ru').includes(needle)
    const inModifiers = item.modifiers.some((mod) =>
      mod.name.toLocaleLowerCase('ru').includes(needle),
    )
    return inDish || inModifiers
  })
})

const stale = computed(
  () =>
    !online.value ||
    menu.isError.value ||
    !menu.dataUpdatedAt.value ||
    now.value - menu.dataUpdatedAt.value > 60_000,
)

function modifierSummary(item: MenuItem): string {
  if (!item.modifiers.length) return 'Без модификаторов'
  const addons = item.modifiers.filter((mod) => mod.type === 'ADDON').length
  const exclusions = item.modifiers.filter((mod) => mod.type === 'EXCLUSION').length
  const parts: string[] = []
  if (addons) parts.push(`${addons} доб.`)
  if (exclusions) parts.push(`${exclusions} искл.`)
  return parts.join(' · ')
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
        <h1>Меню</h1>
      </div>
      <RouterLink class="button primary" :to="{ path: '/menu/new', query: route.query }"
        ><Plus :size="20" />Добавить блюдо</RouterLink
      >
    </header>

    <MenuFeedback :actions="actions" />

    <div v-if="actions.state.pending.length" class="notice warning pending-list">
      <strong>Есть действия с неподтверждённым результатом</strong>
      <RouterLink
        v-for="command in actions.state.pending"
        :key="command.key"
        :to="{
          path: command.kind === 'create-item' ? '/menu/new' : `/menu/${command.itemId}`,
          query: route.query,
        }"
      >
        {{
          command.kind === 'create-item'
            ? `Проверить создание блюда «${command.desired.name ?? ''}»`
            : command.kind === 'create-modifier'
              ? `Проверить добавление модификатора «${command.desired.name ?? ''}»`
              : `Проверить изменения позиции #${command.itemId}`
        }}
      </RouterLink>
    </div>

    <div class="menu-tabs" role="tablist" aria-label="Раздел меню">
      <button
        type="button"
        role="tab"
        :aria-selected="scopeTab === 'active'"
        :class="{ selected: scopeTab === 'active' }"
        @click="scopeTab = 'active'"
      >
        <span>Активные</span>
        <span class="tab-count numeric">{{ activeItems.length }}</span>
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="scopeTab === 'archived'"
        :class="{ selected: scopeTab === 'archived' }"
        @click="scopeTab = 'archived'"
      >
        <span>Архив</span>
        <span class="tab-count numeric">{{ archivedItems.length }}</span>
      </button>
    </div>

    <section class="surface menu-toolbar" aria-label="Поиск и фильтр меню">
      <div class="field search-field">
        <label for="menu-search"><Search :size="18" aria-hidden="true" />Поиск по меню</label>
        <input
          id="menu-search"
          v-model="search"
          class="input"
          type="search"
          placeholder="Например, сыр или морс"
          autocomplete="off"
        />
      </div>
      <div class="field category-filter">
        <label for="menu-category">Категория</label>
        <select id="menu-category" v-model="categoryFilter" class="input">
          <option value="ALL">Все категории</option>
          <option v-for="category in MENU_CATEGORIES" :key="category.value" :value="category.value">
            {{ category.label }}
          </option>
        </select>
      </div>
      <button
        class="button secondary"
        type="button"
        :disabled="menu.isFetching.value || !online"
        @click="menu.refetch()"
      >
        {{ menu.isFetching.value ? 'Обновляем…' : 'Обновить' }}
      </button>
    </section>

    <p v-if="menu.isError.value" class="notice danger" role="alert">
      {{ errorMessage(menu.error.value, 'menu') }}
    </p>
    <p v-if="menu.data.value && stale" class="notice warning" role="status">
      Меню может быть устаревшим. Перед сохранением данные будут проверены.
    </p>

    <div v-if="menu.isPending.value" class="surface skeleton" aria-label="Загружаем меню" />
    <template v-else-if="menu.data.value">
      <p class="small-label menu-count" role="status">
        {{ visible.length }} из {{ scopedItems.length }} позиций
      </p>

      <div v-if="visible.length" class="surface menu-list">
        <article v-for="item in visible" :key="item.id" class="menu-row">
          <CategoryIcon :category="item.category" :photo="item.photo" :size="52" />
          <div class="menu-identity">
            <div class="menu-title-line">
              <strong>{{ item.name }}</strong>
              <span class="badge neutral">{{ categoryLabel(item.category) }}</span>
            </div>
            <p v-if="item.description" class="menu-description">{{ item.description }}</p>
            <div class="menu-meta">
              <span class="numeric"><Clock :size="15" aria-hidden="true" />{{ item.cooking_time }} мин</span>
              <span>{{ modifierSummary(item) }}</span>
            </div>
          </div>
          <div class="menu-status">
            <span v-if="item.is_archived" class="badge neutral">В архиве</span>
            <span v-else class="badge" :class="item.is_available ? 'success' : 'warning'">
              <span class="status-dot" />{{ item.is_available ? 'Доступно' : 'В стоп-листе' }}
            </span>
          </div>
          <div class="menu-price numeric">{{ formatMoney(item.base_price) }}</div>
          <RouterLink
            class="button secondary menu-edit"
            :to="{ path: `/menu/${item.id}`, query: route.query }"
            :aria-label="`Редактировать: ${item.name}`"
            >Редактировать</RouterLink
          >
        </article>
      </div>

      <section v-else class="surface menu-empty">
        <UtensilsCrossed :size="36" />
        <template v-if="menu.data.value.length === 0">
          <h2>В меню пока нет блюд</h2>
          <p class="muted">Добавьте первое блюдо, настройте цену, время приготовления и модификаторы.</p>
          <RouterLink class="button primary" :to="{ path: '/menu/new', query: route.query }"
            ><Plus :size="20" />Добавить блюдо</RouterLink
          >
        </template>
        <template v-else-if="scopedItems.length === 0">
          <h2>{{ scopeTab === 'archived' ? 'В архиве пока пусто' : 'Активных блюд нет' }}</h2>
          <p class="muted">
            {{
              scopeTab === 'archived'
                ? 'Убранные из продажи блюда отображаются здесь; их можно вернуть в меню.'
                : 'Все позиции перенесены в архив или добавьте новое блюдо.'
            }}
          </p>
        </template>
        <template v-else>
          <h2>Ничего не найдено</h2>
          <p class="muted">Попробуйте изменить поисковый запрос или выбрать другую категорию.</p>
          <button
            v-if="search || categoryFilter !== 'ALL'"
            class="button secondary"
            type="button"
            @click="clearFilters"
          >
            Сбросить поиск и фильтр
          </button>
        </template>
      </section>
    </template>
  </template>
  <p v-else class="notice warning" role="status">
    Этот раздел доступен менеджеру точки.
  </p>
</template>

<style scoped>
.pending-list {
  display: grid;
  gap: 8px;
  margin-top: 16px;
}
.menu-tabs {
  display: inline-grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--color-border);
  border-radius: 16px;
  background: var(--color-surface);
}
.menu-tabs button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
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
.menu-tabs button.selected {
  background: var(--color-accent-soft);
  color: var(--color-text);
  font-weight: 600;
}
.menu-tabs button:hover:not(.selected) {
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
.menu-toolbar {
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
.category-filter {
  flex: 0 1 220px;
}
.menu-toolbar label {
  display: flex;
  align-items: center;
  gap: 8px;
}
.menu-count {
  margin: 16px 0 8px;
}
.menu-list {
  overflow: hidden;
}
.menu-row {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto auto auto;
  align-items: center;
  gap: 16px 20px;
  padding: 20px 24px;
}
.menu-row + .menu-row {
  border-top: 1px solid var(--color-border);
}
.menu-identity {
  min-width: 0;
  display: grid;
  gap: 6px;
}
.menu-title-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 10px;
}
.menu-title-line strong {
  font-size: 18px;
  line-height: 24px;
  overflow-wrap: anywhere;
}
.menu-description {
  color: var(--color-text-secondary);
  font-size: 14px;
  line-height: 20px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
}
.menu-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 14px;
  color: var(--color-text-secondary);
  font-size: 14px;
  line-height: 20px;
}
.menu-meta > span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.menu-status {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
}
.menu-price {
  font-size: 18px;
  line-height: 24px;
  font-weight: 700;
  white-space: nowrap;
}
.menu-empty {
  display: grid;
  justify-items: center;
  gap: 16px;
  padding: 40px 24px;
  text-align: center;
}
@media (max-width: 960px) {
  .menu-row {
    grid-template-columns: auto minmax(0, 1fr) auto;
  }
  .menu-status {
    grid-column: 2 / 3;
    flex-direction: row;
    flex-wrap: wrap;
  }
  .menu-price {
    grid-column: 3 / 4;
    grid-row: 1;
  }
  .menu-edit {
    grid-column: 3 / 4;
    grid-row: 2;
  }
}
@media (max-width: 767px) {
  .menu-tabs {
    display: grid;
    width: 100%;
  }
  .menu-toolbar {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 12px;
    padding: 16px;
  }
  .menu-toolbar .search-field {
    grid-column: 1 / -1;
  }
  .menu-toolbar > .button {
    padding-inline: 12px;
  }
  .menu-row {
    grid-template-columns: auto minmax(0, 1fr) minmax(0, auto);
    padding: 16px;
    gap: 12px 16px;
  }
  .menu-identity {
    grid-column: 2 / -1;
  }
  .menu-status {
    grid-area: 2 / 1 / 3 / 3;
  }
  .menu-price {
    grid-area: 2 / 3;
    text-align: right;
    white-space: normal;
    overflow-wrap: anywhere;
  }
  .menu-edit {
    grid-area: 3 / 1 / 4 / -1;
  }
}
</style>
