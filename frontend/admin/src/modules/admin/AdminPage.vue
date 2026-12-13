<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { RouterLink } from 'vue-router'
import { ArrowLeft, Eye, EyeOff, KeyRound, Lock } from '@lucide/vue'
import { isDemoMode } from '../auth/session'
import { ApiError, errorMessage } from '../../shared/api/errors'
import { listAdminPromoCodes } from '../../shared/api/operations'
import type { PlacePromoCodesPage } from '../../shared/api/models'
import { loadAdminPassword, saveAdminPassword } from './adminForm'
import AdminWorkspace from './AdminWorkspace.vue'

const passwordInput = ref(loadAdminPassword())
const passwordField = ref<HTMLInputElement>()
const pageTitle = ref<HTMLElement>()
const passwordVisible = ref(false)
const checking = ref(false)
const authError = ref('')
const access = shallowRef<{ password: string; firstPromoPage: PlacePromoCodesPage }>()
let verification: AbortController | undefined

async function unlock() {
  const password = passwordInput.value
  if (checking.value || !password.trim()) return

  checking.value = true
  authError.value = ''
  const attempt = new AbortController()
  verification = attempt
  try {
    const firstPromoPage = await listAdminPromoCodes(password, { limit: 20 }, attempt.signal)
    if (attempt.signal.aborted) return
    saveAdminPassword(password)
    passwordInput.value = ''
    passwordVisible.value = false
    access.value = { password, firstPromoPage }
    await nextTick()
    pageTitle.value?.focus({ preventScroll: true })
  } catch (error) {
    if (attempt.signal.aborted) return
    saveAdminPassword('')
    authError.value =
      error instanceof ApiError && (error.status === 404 || error.status === 405)
        ? 'Сервер не поддерживает проверку доступа к админке.'
        : errorMessage(error, 'admin')
  } finally {
    checking.value = false
    verification = undefined
  }
}

function useDemoPassword() {
  if (checking.value) return
  passwordInput.value = 'demo-admin'
  void unlock()
}

async function lock(message = '') {
  access.value = undefined
  saveAdminPassword('')
  authError.value = message
  await nextTick()
  passwordField.value?.focus()
}

onMounted(() => {
  if (passwordInput.value.trim()) void unlock()
})
onBeforeUnmount(() => verification?.abort())
</script>

<template>
  <div>
    <header class="admin-topbar">
      <div class="admin-topbar-inner">
        <p class="brand">
          <span class="brand-type">Shawarma <span>Platform</span></span>
        </p>
        <RouterLink to="/login" class="text-button admin-staff-link">
          <ArrowLeft :size="18" aria-hidden="true" />Вход для сотрудников
        </RouterLink>
      </div>
    </header>

    <main class="admin-page" :class="{ 'admin-page-locked': !access }">
      <header class="admin-header">
        <h1 ref="pageTitle" tabindex="-1">Администрирование</h1>
        <p v-if="access" class="muted">Точки, менеджеры и общие промокоды Shawarma Platform.</p>
      </header>

      <div v-if="access" class="admin-access-bar">
        <p class="badge success" role="status"><span class="status-dot" />Доступ открыт</p>
        <button type="button" class="button secondary" @click="lock()">
          <Lock :size="18" aria-hidden="true" />Закрыть доступ
        </button>
      </div>

      <section v-else class="surface admin-access" aria-labelledby="admin-auth-title">
        <div class="admin-card-head">
          <h2 id="admin-auth-title">
            <KeyRound :size="20" aria-hidden="true" />Вход администратора
          </h2>
          <span v-if="isDemoMode" class="badge info"><span class="status-dot" />Демо-режим</span>
        </div>

        <form class="admin-password-form" :aria-busy="checking" @submit.prevent="unlock">
          <div class="field">
            <label for="admin-password">Пароль администратора</label>
            <div class="password-field">
              <input
                id="admin-password"
                ref="passwordField"
                v-model="passwordInput"
                class="input"
                :type="passwordVisible ? 'text' : 'password'"
                autocomplete="current-password"
                placeholder="Введите пароль"
                :disabled="checking"
                :aria-invalid="!!authError"
                :aria-describedby="authError ? 'admin-password-error' : undefined"
                @input="authError = ''"
              />
              <button
                type="button"
                class="icon-button"
                :aria-label="passwordVisible ? 'Скрыть пароль' : 'Показать пароль'"
                :disabled="checking"
                @click="passwordVisible = !passwordVisible"
              >
                <EyeOff v-if="passwordVisible" :size="18" />
                <Eye v-else :size="18" />
              </button>
            </div>
          </div>
          <p v-if="authError" id="admin-password-error" class="field-error" role="alert">
            {{ authError }}
          </p>
          <button
            type="submit"
            class="button primary"
            :disabled="checking || !passwordInput.trim()"
          >
            {{ checking ? 'Проверяем пароль…' : 'Войти' }}
          </button>
        </form>

        <button
          v-if="isDemoMode"
          type="button"
          class="text-button admin-demo-button"
          :disabled="checking"
          @click="useDemoPassword"
        >
          Подставить демо-пароль
        </button>
      </section>

      <AdminWorkspace
        v-if="access"
        :password="access.password"
        :first-promo-page="access.firstPromoPage"
        @access-denied="lock"
      />
    </main>
  </div>
</template>

<style scoped>
.admin-topbar {
  border-bottom: 1px solid var(--color-border);
  background: var(--color-surface);
}
.admin-topbar-inner,
.admin-page {
  width: min(100%, 1200px);
  margin: 0 auto;
  padding-inline: var(--space-4);
}
.admin-topbar-inner,
.admin-access-bar,
.admin-card-head {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-2) var(--space-4);
}
.admin-topbar-inner {
  min-height: 64px;
  padding-block: 8px;
}
.admin-staff-link {
  text-decoration: none;
}
.admin-page {
  display: grid;
  gap: var(--space-5);
  padding-block: var(--space-6) var(--space-12);
}
.admin-page-locked {
  max-width: 520px;
}
.admin-header h1 + p {
  margin-top: var(--space-1);
}
.admin-access {
  display: grid;
  gap: var(--space-4);
  padding: var(--space-4);
}
.admin-card-head h2 {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  font-size: 20px;
  line-height: 28px;
}
.admin-password-form {
  display: grid;
  gap: var(--space-4);
}
.admin-demo-button {
  justify-self: start;
  padding-inline: 0;
  font-size: 14px;
}
@media (min-width: 768px) {
  .admin-topbar-inner,
  .admin-page {
    padding-inline: var(--space-6);
  }
  .admin-page {
    gap: var(--space-6);
    padding-top: var(--space-8);
  }
  .admin-access {
    padding: var(--space-6);
  }
}
</style>
