<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, RouterLink, RouterView } from 'vue-router'
import {
  CookingPot,
  MapPin,
  LogOut,
  ArrowUpRight,
  TicketPercent,
  Users,
  UtensilsCrossed,
} from '@lucide/vue'
import { useSessionStore, isDemoMode } from '../modules/auth/session'
import { usePlace, useManagedPlace, useProfile, useClock, placeStatusLabels } from './query'
import { errorMessage } from '../shared/api/errors'

const session = useSessionStore()
const route = useRoute()
const place = usePlace()
const managedPlace = useManagedPlace()
const profile = useProfile()
const statusPlace = computed(() => (session.canManage ? managedPlace.data.value : place.data.value))
const statusQuery = computed(() => (session.canManage ? managedPlace : place))
const { now, online } = useClock()
const placeStale = computed(
  () =>
    !online.value ||
    statusQuery.value.isError.value ||
    !statusQuery.value.dataUpdatedAt.value ||
    now.value - statusQuery.value.dataUpdatedAt.value > 30_000,
)
const showShell = computed(
  () => session.isAuthenticated && route.path !== '/login' && !route.meta.admin,
)
const employeeName = computed(() => session.profile?.full_name ?? session.employee?.full_name ?? '')
const employeeRole = computed(() =>
  (session.profile?.role ?? session.employee?.role) === 'MANAGER' ? 'Менеджер' : 'Повар',
)
const initials = computed(() =>
  employeeName.value
    .split(' ')
    .slice(0, 2)
    .map((part) => part[0])
    .join(''),
)
</script>

<template>
  <template v-if="showShell">
    <a class="skip-link" href="#main-content">К содержимому</a>
    <aside class="sidebar">
      <RouterLink to="/kitchen" class="brand" aria-label="Shawarma Platform — кухня"
        >shawarma<span>platform<span class="brand-dot">.</span></span></RouterLink
      >
      <p class="sidebar-caption">РАБОЧЕЕ МЕСТО</p>
      <nav class="navigation" aria-label="Основная навигация">
        <RouterLink to="/kitchen" :class="{ active: route.path.startsWith('/kitchen') }"
          ><CookingPot :size="21" /><span>Кухня</span></RouterLink
        >
        <RouterLink to="/place" active-class="active"
          ><MapPin :size="21" /><span>Точка</span></RouterLink
        >
        <RouterLink
          v-if="session.canManage"
          to="/menu"
          :class="{ active: route.path.startsWith('/menu') }"
          ><UtensilsCrossed :size="21" /><span>Меню</span></RouterLink
        >
        <RouterLink
          v-if="session.canManage"
          to="/promos"
          :class="{ active: route.path.startsWith('/promos') }"
          ><TicketPercent :size="21" /><span>Промокоды</span></RouterLink
        >
        <RouterLink
          v-if="session.canManage"
          to="/employees"
          :class="{ active: route.path.startsWith('/employees') }"
          ><Users :size="21" /><span>Сотрудники</span></RouterLink
        >
      </nav>
      <div class="sidebar-bottom">
        <span class="small-label">Всё для спокойной смены</span>
        <p>Заказы под рукой.<br />Команда в одном ритме.</p>
        <ArrowUpRight :size="20" aria-hidden="true" />
      </div>
    </aside>
    <div class="workspace">
      <header class="topbar">
        <div class="place-context">
          <MapPin :size="20" aria-hidden="true" />
          <div>
            <strong>{{ statusPlace?.name || place.data.value?.name || 'Ваша точка' }}</strong
            ><span v-if="place.data.value" class="small-label place-address">{{
              place.data.value.address
            }}</span
            ><span v-else class="small-label">{{
              place.isError.value ? 'Не удалось загрузить точку' : 'Загружаем данные точки…'
            }}</span>
          </div>
        </div>
        <div class="topbar-right">
          <span
            v-if="statusPlace"
            class="badge place-badge"
            :class="placeStale ? 'neutral' : statusPlace.status === 'OPEN' ? 'success' : 'warning'"
            ><span class="status-dot" />{{
              placeStale ? 'Статус требует обновления' : placeStatusLabels[statusPlace.status]
            }}</span
          >
          <div class="employee" :title="`${employeeName} · ${employeeRole}`">
            <span class="avatar">{{ initials }}</span>
            <div>
              <strong>{{ employeeName }}</strong
              ><span class="small-label">{{ employeeRole }}</span>
            </div>
          </div>
          <button
            class="icon-button logout"
            aria-label="Выйти из аккаунта"
            title="Выйти из аккаунта"
            @click="void session.signOut()"
          >
            <LogOut :size="20" /><span>Выйти</span>
          </button>
        </div>
      </header>
      <div v-if="isDemoMode" class="demo-strip">
        <span class="status-dot" />Демо-данные<span class="demo-detail"
          >Можно спокойно попробовать: изменения остаются в этой вкладке.</span
        >
        <span class="demo-detail-mobile">· изменения в этой вкладке</span>
      </div>
      <main id="main-content" class="main-content" tabindex="-1">
        <div
          v-if="session.roleChanged || session.managementDenied"
          class="notice warning session-notice"
          role="status"
        >
          <p>
            {{
              session.roleChanged
                ? 'Роль изменилась. Войдите снова, чтобы обновить доступ.'
                : 'Доступ к управлению не подтверждён. Войдите снова.'
            }}
          </p>
          <button class="button secondary" @click="void session.signOut()">Войти снова</button>
        </div>
        <div v-else-if="session.profileError" class="notice warning session-notice" role="alert">
          <p>
            Не удалось подтвердить профиль. {{ errorMessage(session.profileError) }} Перед
            изменениями проверим доступ повторно.
          </p>
          <button
            class="button secondary"
            :disabled="session.profilePending"
            @click="profile.refetch()"
          >
            Проверить доступ
          </button>
        </div>
        <p v-else-if="!session.profile" class="notice neutral session-notice" role="status">
          Проверяем профиль и доступ…
        </p>
        <RouterView
          :key="
            route.meta.manager
              ? `${session.generation}:${session.accessGeneration}:${route.path}`
              : session.generation
          "
        />
      </main>
      <footer class="page-footer"><span>Shawarma Platform</span><span>Хорошей смены!</span></footer>
    </div>
  </template>
  <RouterView v-else />
</template>
