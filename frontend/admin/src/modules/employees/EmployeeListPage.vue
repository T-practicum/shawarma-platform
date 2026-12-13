<script setup lang="ts">
import { computed, nextTick, onMounted } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { Plus, Search, Users } from '@lucide/vue'
import { useSessionStore } from '../auth/session'
import { useClock } from '../../app/query'
import { errorMessage } from '../../shared/api/errors'
import { useEmployees } from './useEmployees'
import { useEmployeeActions } from './useEmployeeActions'
import EmployeeFeedback from './EmployeeFeedback.vue'

const session = useSessionStore()
const route = useRoute()
const router = useRouter()
const employees = useEmployees()
const actions = useEmployeeActions()
const { now, online } = useClock()
const search = computed({
  get: () => (typeof route.query.q === 'string' ? route.query.q : ''),
  set: (value: string) => {
    void router.replace({ query: { ...route.query, q: value || undefined } })
  },
})
const filter = computed({
  get: () =>
    ['active', 'inactive'].includes(String(route.query.status))
      ? String(route.query.status)
      : 'all',
  set: (value: string) => {
    void router.replace({ query: { ...route.query, status: value === 'all' ? undefined : value } })
  },
})
function clearFilters() {
  void router.replace({ query: { ...route.query, q: undefined, status: undefined } })
}
const visible = computed(() => {
  const needle = search.value.toLocaleLowerCase('ru')
  return (employees.data.value ?? []).filter(
    (employee) =>
      (filter.value === 'all' || employee.is_active === (filter.value === 'active')) &&
      (!needle ||
        `${employee.full_name} ${employee.username}`.toLocaleLowerCase('ru').includes(needle)),
  )
})
const stale = computed(
  () =>
    !online.value ||
    employees.isError.value ||
    !employees.dataUpdatedAt.value ||
    now.value - employees.dataUpdatedAt.value > 60_000,
)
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
        <h1>Сотрудники</h1>
        <p class="muted">Доступ и роли вашей команды.</p>
      </div>
      <RouterLink class="button primary" :to="{ path: '/employees/new', query: route.query }"
        ><Plus :size="20" />Добавить сотрудника</RouterLink
      >
    </header>
    <EmployeeFeedback :actions="actions" />
    <div v-if="actions.state.pending.length" class="notice warning pending-list">
      <strong>Есть действия с неподтверждённым результатом</strong>
      <RouterLink
        v-for="command in actions.state.pending"
        :key="command.key"
        :to="{
          path: command.kind === 'create' ? '/employees/new' : `/employees/${command.employeeId}`,
          query: route.query,
        }"
      >
        Проверить {{ command.username }}{{ command.kind === 'password' ? ' · смена пароля' : '' }}
      </RouterLink>
    </div>
    <section class="surface employee-toolbar" aria-label="Поиск сотрудников">
      <div class="field search-field">
        <label for="employee-search"><Search :size="18" />Имя или логин</label>
        <input
          id="employee-search"
          v-model="search"
          class="input"
          type="search"
          autocomplete="off"
        />
      </div>
      <div class="field">
        <label for="employee-filter">Показывать</label
        ><select id="employee-filter" v-model="filter" class="input">
          <option value="all">Все</option>
          <option value="active">Активные</option>
          <option value="inactive">Отключённые</option>
        </select>
      </div>
      <button
        class="button secondary"
        :disabled="employees.isFetching.value || !online"
        @click="employees.refetch()"
      >
        {{ employees.isFetching.value ? 'Обновляем…' : 'Обновить' }}
      </button>
    </section>
    <p v-if="employees.isError.value" class="notice danger" role="alert">
      {{ errorMessage(employees.error.value, 'employee') }}
    </p>
    <p v-if="employees.data.value && stale" class="notice warning" role="status">
      Список может быть устаревшим. Перед сохранением данные будут проверены.
    </p>
    <div
      v-if="employees.isPending.value"
      class="surface skeleton"
      aria-label="Загружаем сотрудников"
    />
    <template v-else-if="employees.data.value">
      <p class="small-label employee-count" role="status">
        {{ visible.length }} из {{ employees.data.value.length }} сотрудников
      </p>
      <div v-if="visible.length" class="surface employee-list">
        <article v-for="employee in visible" :key="employee.id" class="employee-row">
          <div class="employee-identity">
            <strong>{{ employee.full_name }}</strong
            ><span class="small-label">{{ employee.username }}</span>
          </div>
          <span class="employee-role"
            >{{ employee.role === 'MANAGER' ? 'Менеджер' : 'Повар'
            }}<span v-if="employee.id === session.employee?.employee_id" class="small-label"
              >Это вы</span
            ></span
          >
          <span class="badge" :class="employee.is_active ? 'success' : 'neutral'">{{
            employee.is_active ? 'Активен' : 'Отключён'
          }}</span>
          <RouterLink
            class="button secondary"
            :to="{ path: `/employees/${employee.id}`, query: route.query }"
            :aria-label="`Редактировать: ${employee.full_name}`"
            >Редактировать</RouterLink
          >
        </article>
      </div>
      <section v-else class="surface employee-empty">
        <Users :size="36" />
        <h2>{{ employees.data.value.length ? 'Ничего не найдено' : 'Сотрудников пока нет' }}</h2>
        <p class="muted">
          {{
            employees.data.value.length
              ? 'Измените поиск или фильтр.'
              : 'Добавьте сотрудника, чтобы выдать доступ к точке.'
          }}
        </p>
        <button
          v-if="search || filter !== 'all'"
          class="button secondary"
          @click="clearFilters"
        >
          Сбросить поиск и фильтр
        </button>
      </section>
    </template>
  </template>
  <p v-else class="notice warning" role="status">
    Управление сотрудниками доступно менеджеру после проверки профиля.
  </p>
</template>

<style scoped>
.employee-toolbar {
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
.employee-toolbar label {
  display: flex;
  align-items: center;
  gap: 8px;
}
.employee-count {
  margin: 16px 0 8px;
}
.employee-list {
  overflow: hidden;
}
.employee-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(90px, 0.45fr) 110px auto;
  align-items: center;
  gap: 20px;
  padding: 20px 24px;
}
.employee-row + .employee-row {
  border-top: 1px solid var(--color-border);
}
.employee-identity,
.employee-role {
  min-width: 0;
  overflow-wrap: anywhere;
}
.employee-row .badge {
  justify-self: start;
}
.employee-empty {
  display: grid;
  justify-items: center;
  gap: 16px;
  padding: 40px 24px;
  text-align: center;
}
.pending-list {
  display: grid;
  gap: 8px;
  margin-top: 16px;
}
@media (max-width: 767px) {
  .employee-toolbar {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 12px;
    padding: 16px;
  }
  .employee-toolbar .search-field {
    grid-column: 1 / -1;
  }
  .employee-toolbar > .button {
    padding-inline: 12px;
  }
  .employee-row {
    grid-template-columns: minmax(0, 1fr) auto;
    padding: 20px;
    gap: 12px;
  }
  .employee-identity {
    grid-column: 1 / -1;
  }
  .employee-row .button {
    grid-column: 1 / -1;
  }
}
</style>
