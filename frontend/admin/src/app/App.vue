<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, RouterLink, RouterView } from 'vue-router'
import {
  CookingPot,
  ListX,
  MapPin,
  LogOut,
  Ellipsis,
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
const managementLinks = [
  { path: '/menu', title: 'Меню', icon: UtensilsCrossed },
  { path: '/promos', title: 'Промокоды', icon: TicketPercent },
  { path: '/employees', title: 'Сотрудники', icon: Users },
]
const moreOpen = ref(false)
const moreToggle = ref<HTMLButtonElement>()
const isSection = (path: string) => route.path === path || route.path.startsWith(`${path}/`)
const managementActive = computed(() => managementLinks.some(({ path }) => isSection(path)))
watch(
  () => route.path,
  () => {
    moreOpen.value = false
  },
)

function closeMore(restoreFocus = false) {
  if (!moreOpen.value) return
  moreOpen.value = false
  if (restoreFocus) moreToggle.value?.focus()
}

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
    <aside class="sidebar" @keydown.esc="closeMore(true)">
      <div v-if="moreOpen" class="navigation-dismiss" aria-hidden="true" @click="closeMore(true)" />
      <div class="sidebar-inner">
        <RouterLink
          to="/kitchen"
          class="brand sidebar-brand"
          aria-label="Shawarma Platform — кухня"
        >
          <span class="brand-type">Shawarma<span>Platform</span></span>
        </RouterLink>
        <nav class="navigation" aria-label="Основная навигация">
          <RouterLink to="/kitchen" :class="{ active: isSection('/kitchen') }" @click="closeMore()">
            <CookingPot :size="20" aria-hidden="true" /><span>Кухня</span>
          </RouterLink>
          <RouterLink to="/stop-list" active-class="active" @click="closeMore()">
            <ListX :size="20" aria-hidden="true" /><span>Стоп-лист</span>
          </RouterLink>
          <RouterLink to="/place" active-class="active" @click="closeMore()">
            <MapPin :size="20" aria-hidden="true" /><span>Точка</span>
          </RouterLink>
          <template v-if="session.canManage">
            <button
              ref="moreToggle"
              type="button"
              class="navigation-more"
              :class="{ active: moreOpen || managementActive }"
              :aria-expanded="moreOpen"
              aria-controls="management-navigation"
              @click="moreOpen = !moreOpen"
            >
              <Ellipsis :size="20" aria-hidden="true" /><span>Ещё</span>
            </button>
            <div
              id="management-navigation"
              class="navigation-management"
              :class="{ 'is-open': moreOpen }"
            >
              <RouterLink
                v-for="link in managementLinks"
                :key="link.path"
                :to="link.path"
                :class="{ active: isSection(link.path) }"
                @click="closeMore(true)"
              >
                <component :is="link.icon" :size="20" aria-hidden="true" /><span>{{
                  link.title
                }}</span>
              </RouterLink>
            </div>
          </template>
        </nav>
      </div>
    </aside>
    <div class="workspace">
      <header class="topbar">
        <RouterLink to="/place" class="place-context">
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
        </RouterLink>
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
      <div v-if="isDemoMode" class="demo-strip">Демо-режим · Данные для пробной смены</div>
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
    </div>
  </template>
  <RouterView v-else />
</template>
