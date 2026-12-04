<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useForm, useField } from 'vee-validate'
import InputText from 'primevue/inputtext'
import Button from 'primevue/button'
import { ArrowRight, Eye, EyeOff, CookingPot } from '@lucide/vue'
import { login } from '../../shared/api/operations'
import { errorMessage } from '../../shared/api/errors'
import { employeeUsernameSchema } from '../../shared/api/models'
import { useSessionStore, isDemoMode } from './session'
import { safeRedirect } from '../../app/router'

const session = useSessionStore()
const route = useRoute()
const router = useRouter()
const visible = ref(false)
const failure = ref('')
const retryingRestore = ref(false)
async function retryRestoreSession() {
  if (retryingRestore.value) return
  retryingRestore.value = true
  try {
    if (await session.retryRestore()) {
      await router.replace(safeRedirect(route.query.redirect))
    }
  } finally {
    retryingRestore.value = false
  }
}
const { handleSubmit, isSubmitting, errors } = useForm({
  validationSchema: {
    username: (value: string) =>
      employeeUsernameSchema.safeParse(value).success ||
      'Введите корректный логин: от 1 до 50 символов',
    password: (value: string) => value?.length > 0 || 'Введите пароль',
  },
  initialValues: { username: isDemoMode ? 'cook' : '', password: isDemoMode ? 'demo1234' : '' },
})
const { value: username } = useField<string>('username')
const { value: password } = useField<string>('password')
const submit = handleSubmit(async (values) => {
  failure.value = ''
  try {
    session.establish(await login(values))
    password.value = ''
    await router.replace(safeRedirect(route.query.redirect))
  } catch (error) {
    failure.value = errorMessage(error, 'login')
  }
})
</script>

<template>
  <main class="login-page">
    <div class="login-intro">
      <span class="login-symbol"><CookingPot :size="32" :stroke-width="1.7" /></span>
      <p class="brand login-brand">
        shawarma<span>platform<span class="brand-dot">.</span></span>
      </p>
      <p>Заказы, меню и работа точки</p>
    </div>
    <section class="login-card" aria-labelledby="login-title">
      <span class="eyebrow">РАБОЧЕЕ МЕСТО</span>
      <h1 id="login-title">Хорошей смены</h1>
      <p class="muted">Вход для сотрудников</p>
      <div v-if="isDemoMode" class="notice info">
        <strong>Вы в демо-режиме</strong>
        <p>Вход уже заполнен. Можно пройти путь заказа от кухни до выдачи.</p>
      </div>
      <div
        v-if="session.restoreError"
        class="notice warning session-notice"
        role="status"
      >
        <p>Не удалось проверить сохранённую сессию: {{ errorMessage(session.restoreError) }}</p>
        <button
          type="button"
          class="button secondary"
          :disabled="retryingRestore || isSubmitting"
          @click="retryRestoreSession"
        >
          {{ retryingRestore ? 'Проверяем…' : 'Повторить проверку' }}
        </button>
      </div>
      <div
        v-else-if="session.logoutReason && session.logoutReason !== 'logout'"
        class="notice warning"
        role="status"
      >
        Сессия завершилась. Войдите снова, чтобы продолжить работу.
      </div>
      <form class="login-form" novalidate @submit="submit">
        <div class="field">
          <label for="username">Логин</label
          ><InputText
            id="username"
            v-model="username"
            class="input"
            autocomplete="username"
            :aria-invalid="!!errors.username"
            aria-describedby="username-error"
            :disabled="isSubmitting"
          /><span v-if="errors.username" id="username-error" class="field-error">{{
            errors.username
          }}</span>
        </div>
        <div class="field">
          <label for="password">Пароль</label>
          <div class="password-field">
            <InputText
              id="password"
              v-model="password"
              class="input"
              :type="visible ? 'text' : 'password'"
              autocomplete="current-password"
              :aria-invalid="!!errors.password"
              aria-describedby="password-error"
              :disabled="isSubmitting"
            /><button
              type="button"
              class="icon-button"
              :aria-label="visible ? 'Скрыть пароль' : 'Показать пароль'"
              @click="visible = !visible"
            >
              <EyeOff v-if="visible" :size="20" /><Eye v-else :size="20" />
            </button>
          </div>
          <span v-if="errors.password" id="password-error" class="field-error">{{
            errors.password
          }}</span>
        </div>
        <p v-if="failure" class="notice danger" role="alert">{{ failure }}</p>
        <Button type="submit" class="button primary login-submit" :disabled="isSubmitting"
          ><span>{{ isSubmitting ? 'Входим…' : 'Войти' }}</span
          ><ArrowRight v-if="!isSubmitting" :size="20"
        /></Button>
      </form>
      <p class="login-help">Нет доступа? Обратитесь к менеджеру вашей точки.</p>
      <details v-if="isDemoMode" class="demo-accounts">
        <summary>Учётные записи для демонстрации</summary>
        <p>
          <code>cook</code> / <code>manager</code> — первая точка.<br /><code>cook_2</code> /
          <code>manager_2</code> — вторая точка.<br />Пароль для всех: <code>demo1234</code>.
        </p>
      </details>
    </section>
    <p class="login-footer">Учебный проект в рамках проектного практикума Т-Банка</p>
  </main>
</template>
