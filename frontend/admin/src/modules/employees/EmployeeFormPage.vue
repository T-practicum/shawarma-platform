<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import Dialog from 'primevue/dialog'
import { ArrowLeft, Eye, EyeOff } from '@lucide/vue'
import { useSessionStore } from '../auth/session'
import { useClock } from '../../app/query'
import { errorMessage } from '../../shared/api/errors'
import {
  employeeCreateSchema,
  employeeUpdateSchema,
  employeePasswordSchema,
  type Employee,
  type EmployeeCreate,
} from '../../shared/api/models'
import { buildEmployeePatch } from './employeeForm'
import { useEmployees } from './useEmployees'
import { useEmployeeActions } from './useEmployeeActions'
import EmployeeFeedback from './EmployeeFeedback.vue'

const session = useSessionStore()
const route = useRoute()
const router = useRouter()
const employees = useEmployees()
const actions = useEmployeeActions()
const { online } = useClock()
const isNew = computed(() => route.path === '/employees/new')
const employeeId = computed(() => Number(route.params.employeeId))
const baseline = ref<Employee | null>(null)
const fullName = ref('')
const username = ref('')
const role = ref<Employee['role']>('COOK')
const password = ref('')
const showPassword = ref(false)
const passwordOpen = ref(false)
const fieldErrors = ref<Record<string, string>>({})
const disableDialog = ref(false)
const leaveDialog = ref(false)
let decideLeave: ((leave: boolean) => void) | undefined
let allowLeave = false
const latest = computed(() =>
  employees.data.value?.find((employee) => employee.id === employeeId.value),
)
const command = computed(() =>
  isNew.value
    ? actions.state.pending.find((pending) => pending.kind === 'create')
    : actions.state.pending.find((pending) => pending.employeeId === employeeId.value),
)
const busy = computed(() => actions.state.busyKey !== null)
const self = computed(() => baseline.value?.id === session.employee?.employee_id)
const changes = computed(() =>
  baseline.value
    ? buildEmployeePatch(baseline.value, { full_name: fullName.value, role: role.value })
    : {},
)
const profileDirty = computed(() =>
  isNew.value
    ? !!(fullName.value || username.value || role.value !== 'COOK')
    : Object.keys(changes.value).length > 0,
)
const dirty = computed(() => profileDirty.value || password.value !== '')
const canSubmit = computed(
  () =>
    !busy.value &&
    online.value &&
    (!command.value || (isNew.value && actions.state.retryAllowed === command.value.key)),
)
const backToList = computed(() => ({
  path: '/employees',
  query: { q: route.query.q, status: route.query.status },
}))
const changedRemotely = computed(
  () =>
    baseline.value &&
    latest.value &&
    ['full_name', 'role', 'is_active'].some(
      (field) =>
        baseline.value![field as keyof Employee] !== latest.value![field as keyof Employee],
    ),
)
const dialogPt = {
  mask: { class: 'dialog-mask' },
  header: { class: 'dialog-header' },
  title: { class: 'dialog-title', style: { minWidth: '0', overflowWrap: 'anywhere' } },
  content: { class: 'dialog-content' },
  pcCloseButton: { root: { class: 'icon-button' } },
}

function install(employee: Employee) {
  baseline.value = { ...employee }
  fullName.value = employee.full_name
  username.value = employee.username
  role.value = employee.role
  fieldErrors.value = {}
}
function reset() {
  baseline.value = null
  fullName.value = ''
  username.value = ''
  role.value = 'COOK'
  password.value = ''
  passwordOpen.value = false
  showPassword.value = false
  fieldErrors.value = {}
  disableDialog.value = false
  allowLeave = false
  if (isNew.value && command.value) {
    username.value = command.value.username
    fullName.value = command.value.desired.full_name ?? ''
    role.value = command.value.desired.role ?? 'COOK'
  }
  if (!isNew.value && latest.value) install(latest.value)
}
watch(() => route.path, reset, { immediate: true })
watch(latest, (employee) => {
  if (!isNew.value && !baseline.value && employee) install(employee)
})
watch(
  () => session.canManage,
  (allowed) => {
    if (!allowed) {
      password.value = ''
      passwordOpen.value = false
      disableDialog.value = false
    }
  },
)

function confirmLeave(leave: boolean) {
  leaveDialog.value = false
  decideLeave?.(leave)
  decideLeave = undefined
}
function guardLeave() {
  if (allowLeave || !session.canManage || (!dirty.value && !busy.value)) return true
  if (decideLeave) return false
  leaveDialog.value = true
  return new Promise<boolean>((resolve) => {
    decideLeave = resolve
  })
}
onBeforeRouteLeave(guardLeave)
onBeforeRouteUpdate((to, from) => (to.path === from.path ? true : guardLeave()))
const beforeUnload = (event: BeforeUnloadEvent) => {
  if (!dirty.value) return
  event.preventDefault()
  event.returnValue = ''
}
window.addEventListener('beforeunload', beforeUnload)
onBeforeUnmount(() => {
  password.value = ''
  decideLeave?.(true)
  window.removeEventListener('beforeunload', beforeUnload)
})

async function focusError() {
  await nextTick()
  document.querySelector<HTMLElement>('.employee-form [aria-invalid="true"]')?.focus()
}
function showValidation(issues: { path: PropertyKey[]; message: string }[]) {
  const labels: Record<string, string> = {
    full_name: 'Имя — от 1 до 100 символов, без недопустимых символов.',
    username: 'Логин — от 1 до 50 символов, без недопустимых символов.',
    password: 'Пароль — от 1 до 64 символов. Пробелы сохраняются.',
    role: 'Выберите роль сотрудника.',
  }
  fieldErrors.value = {}
  for (const issue of issues) {
    const key = String(issue.path[0] ?? 'form')
    fieldErrors.value[key] = labels[key] ?? issue.message
  }
  void focusError()
}
async function save() {
  if (!canSubmit.value || !session.canManage) return
  fieldErrors.value = {}
  if (isNew.value) {
    const parsed = employeeCreateSchema.safeParse({
      username: username.value,
      full_name: fullName.value,
      role: role.value,
      password: password.value,
    })
    if (!parsed.success) {
      showValidation(parsed.error.issues)
      return
    }
    const request = actions.create(parsed.data as EmployeeCreate)
    password.value = ''
    showPassword.value = false
    const employee = await request
    if (employee) {
      allowLeave = true
      await router.replace({ path: `/employees/${employee.id}`, query: backToList.value.query })
    } else if (actions.state.failureCode === 'EMPLOYEE_USERNAME_ALREADY_REGISTERED') {
      fieldErrors.value.username =
        'Этот логин уже занят, в том числе сотрудником другой точки или отключённой записью.'
      await focusError()
    }
  } else if (baseline.value && Object.keys(changes.value).length) {
    const parsed = employeeUpdateSchema.safeParse(changes.value)
    if (!parsed.success) {
      showValidation(parsed.error.issues)
      return
    }
    const employee = await actions.update(baseline.value, changes.value)
    if (employee) install(employee)
  }
}
async function savePassword() {
  if (
    !baseline.value ||
    busy.value ||
    !online.value ||
    (command.value &&
      (command.value.kind !== 'password' || actions.state.retryAllowed !== command.value.key))
  )
    return
  const parsed = employeePasswordSchema.safeParse(password.value)
  if (!parsed.success) {
    showValidation([{ path: ['password'], message: 'Проверьте пароль.' }])
    return
  }
  fieldErrors.value = {}
  const request = actions.update(baseline.value, { password: parsed.data })
  password.value = ''
  showPassword.value = false
  const employee = await request
  if (employee) {
    passwordOpen.value = false
    // A separate password save must not silently rebase an unsaved profile draft
    // over another manager's changes. The comparison panel keeps that explicit.
    if (!profileDirty.value) install(employee)
  }
}
function closePassword() {
  password.value = ''
  showPassword.value = false
  passwordOpen.value = false
  fieldErrors.value = {}
}
async function changeActivity() {
  if (
    !baseline.value ||
    busy.value ||
    !online.value ||
    command.value ||
    profileDirty.value ||
    self.value
  )
    return
  const employee = await actions.update(baseline.value, { is_active: !baseline.value.is_active })
  if (employee) install(employee)
  disableDialog.value = false
}
function keepDraft() {
  if (latest.value) baseline.value = { ...latest.value }
}
</script>

<template>
  <template v-if="session.canManage">
    <RouterLink class="text-button" :to="backToList"
      ><ArrowLeft :size="18" />К сотрудникам</RouterLink
    >
    <header class="page-heading">
      <div>
        <p class="eyebrow">КОМАНДА ТОЧКИ</p>
        <h1>{{ isNew ? 'Новый сотрудник' : 'Карточка сотрудника' }}</h1>
        <p class="muted">
          {{ isNew ? 'Создайте доступ к вашей точке.' : 'Роль, имя и доступ сотрудника.' }}
        </p>
      </div>
    </header>
    <div class="employee-form">
      <EmployeeFeedback :actions="actions" :command="command" />
      <p v-if="!online" class="notice warning" role="status">
        Нет связи. Изменения можно сохранить после подключения и проверки данных.
      </p>
      <p v-if="employees.isError.value" class="notice danger" role="alert">
        {{ errorMessage(employees.error.value, 'employee') }}
        <button
          class="text-button"
          :disabled="employees.isFetching.value"
          @click="employees.refetch()"
        >
          Обновить список
        </button>
      </p>
      <div
        v-if="!isNew && employees.isPending.value"
        class="surface skeleton"
        aria-label="Загружаем сотрудника"
      />
      <p v-else-if="!isNew && employees.data.value && !latest" class="notice warning">
        Сотрудник не найден в вашей точке. Вернитесь к списку.
      </p>
      <template v-if="isNew || (baseline && latest)">
        <div v-if="changedRemotely && latest" class="notice warning" role="status">
          <strong>Данные изменились</strong>
          <p>
            Сейчас в списке: {{ latest.full_name }},
            {{ latest.role === 'MANAGER' ? 'менеджер' : 'повар' }},
            {{ latest.is_active ? 'активен' : 'отключён' }}. Ваши поля сохранены.
          </p>
          <div class="form-actions">
            <button class="button secondary" :disabled="busy" @click="install(latest)">
              Принять актуальные значения
            </button>
            <button class="button secondary" :disabled="busy" @click="keepDraft">
              Оставить мои изменения
            </button>
          </div>
        </div>
        <form class="surface form-section" novalidate @submit.prevent="save">
          <h2>Основные данные</h2>
          <div class="field">
            <label for="employee-name">Имя сотрудника</label
            ><input
              id="employee-name"
              v-model="fullName"
              class="input"
              autocomplete="off"
              :disabled="busy || (!!command && !canSubmit)"
              :aria-invalid="!!fieldErrors.full_name"
              aria-describedby="employee-name-error"
            />
            <span v-if="fieldErrors.full_name" id="employee-name-error" class="field-error">{{
              fieldErrors.full_name
            }}</span>
          </div>
          <div class="field">
            <label for="employee-username">Логин</label
            ><input
              id="employee-username"
              v-model="username"
              class="input"
              autocomplete="off"
              autocapitalize="none"
              spellcheck="false"
              :readonly="!isNew || !!command"
              :disabled="busy"
              :aria-invalid="!!fieldErrors.username"
              aria-describedby="employee-username-hint employee-username-error"
            />
            <span id="employee-username-hint" class="small-label">{{
              isNew
                ? 'Уникален для всех точек, включая отключённые записи.'
                : 'Логин и точку изменить нельзя.'
            }}</span>
            <span v-if="fieldErrors.username" id="employee-username-error" class="field-error">{{
              fieldErrors.username
            }}</span>
          </div>
          <div class="field">
            <label for="employee-role">Роль</label
            ><select
              id="employee-role"
              v-model="role"
              class="input"
              :disabled="busy || self || (!!command && !canSubmit)"
              :aria-invalid="!!fieldErrors.role"
              aria-describedby="employee-role-hint"
            >
              <option value="COOK">Повар</option>
              <option value="MANAGER">Менеджер</option>
            </select>
            <span id="employee-role-hint" class="small-label">{{
              self
                ? 'Нельзя понизить собственную роль. Менеджер также может работать поваром.'
                : role === 'MANAGER'
                  ? 'Может также работать с заказами и стоп-листом.'
                  : 'Работает с заказами и стоп-листом.'
            }}</span>
            <span v-if="fieldErrors.role" class="field-error">{{ fieldErrors.role }}</span>
          </div>
          <div v-if="isNew" class="field">
            <label for="employee-password">Пароль</label>
            <div class="password-field">
              <input
                id="employee-password"
                v-model="password"
                class="input"
                :type="showPassword ? 'text' : 'password'"
                autocomplete="new-password"
                :disabled="!canSubmit"
                :aria-invalid="!!fieldErrors.password"
                aria-describedby="employee-password-hint employee-password-error"
              />
              <button
                class="icon-button"
                type="button"
                :aria-label="showPassword ? 'Скрыть пароль' : 'Показать пароль'"
                @click="showPassword = !showPassword"
              >
                <EyeOff v-if="showPassword" :size="20" /><Eye v-else :size="20" />
              </button>
            </div>
            <span id="employee-password-hint" class="small-label"
              >1–64 символа. Пробелы сохраняются. После отправки поле очищается.</span
            >
            <span v-if="fieldErrors.password" id="employee-password-error" class="field-error">{{
              fieldErrors.password
            }}</span>
          </div>
          <p v-if="fieldErrors.form" class="field-error" role="alert">{{ fieldErrors.form }}</p>
          <div class="form-actions">
            <button
              class="button primary"
              type="submit"
              :disabled="!canSubmit || (!isNew && !profileDirty)"
            >
              {{ busy ? 'Сохраняем…' : isNew ? 'Добавить сотрудника' : 'Сохранить данные' }}
            </button>
            <button
              v-if="!isNew && baseline"
              class="button secondary"
              type="button"
              :disabled="busy || !profileDirty"
              @click="install(baseline)"
            >
              Отменить изменения
            </button>
          </div>
        </form>
        <template v-if="!isNew && baseline">
          <section class="surface form-section" aria-labelledby="employee-access">
            <h2 id="employee-access">Доступ к точке</h2>
            <span class="badge" :class="baseline.is_active ? 'success' : 'neutral'">{{
              baseline.is_active ? 'Активен' : 'Отключён'
            }}</span>
            <p class="muted">
              Отключение отзывает refresh-сессии и запрещает новые входы. Ранее выданный доступ
              действует до истечения текущего токена.
            </p>
            <p v-if="self" class="small-label">
              Вы не можете отключить собственную учётную запись.
            </p>
            <p v-if="profileDirty" class="small-label">
              Сначала сохраните или отмените изменения имени и роли.
            </p>
            <button
              class="button"
              :class="baseline.is_active ? 'secondary danger-text' : 'primary'"
              :disabled="busy || !!command || self || !online || profileDirty"
              @click="baseline.is_active ? (disableDialog = true) : changeActivity()"
            >
              {{ baseline.is_active ? 'Отключить сотрудника' : 'Восстановить доступ' }}
            </button>
          </section>
          <section class="surface form-section" aria-labelledby="employee-password-title">
            <h2 id="employee-password-title">Смена пароля</h2>
            <p class="muted">
              Пароль сохраняется отдельно и отзывает refresh-сессии. Ранее выданный доступ
              действует до истечения текущего токена.
            </p>
            <button
              v-if="!passwordOpen"
              class="button secondary"
              :disabled="busy || (!!command && command.kind !== 'password')"
              @click="passwordOpen = true"
            >
              Задать новый пароль
            </button>
            <form v-else novalidate class="password-form" @submit.prevent="savePassword">
              <div class="field">
                <label for="employee-new-password">Новый пароль</label>
                <div class="password-field">
                  <input
                    id="employee-new-password"
                    v-model="password"
                    class="input"
                    :type="showPassword ? 'text' : 'password'"
                    autocomplete="new-password"
                    :disabled="busy"
                    :aria-invalid="!!fieldErrors.password"
                    aria-describedby="new-password-hint new-password-error"
                  />
                  <button
                    class="icon-button"
                    type="button"
                    :aria-label="showPassword ? 'Скрыть пароль' : 'Показать пароль'"
                    @click="showPassword = !showPassword"
                  >
                    <EyeOff v-if="showPassword" :size="20" /><Eye v-else :size="20" />
                  </button>
                </div>
                <span id="new-password-hint" class="small-label"
                  >1–64 символа. Пробелы сохраняются. После отправки поле очищается.</span
                ><span v-if="fieldErrors.password" id="new-password-error" class="field-error">{{
                  fieldErrors.password
                }}</span>
              </div>
              <div class="form-actions">
                <button
                  class="button primary"
                  type="submit"
                  :disabled="
                    busy || !online || (!!command && actions.state.retryAllowed !== command.key)
                  "
                >
                  Сохранить новый пароль
                </button>
                <button
                  class="button secondary"
                  type="button"
                  :disabled="busy"
                  @click="closePassword"
                >
                  Закрыть
                </button>
              </div>
            </form>
          </section>
        </template>
      </template>
    </div>
    <Dialog
      :visible="disableDialog"
      modal
      class="cancel-dialog"
      :header="`Отключить ${baseline?.full_name}?`"
      :closable="!busy"
      :close-on-escape="!busy"
      :draggable="false"
      :pt="dialogPt"
      @update:visible="!$event && !busy && (disableDialog = false)"
    >
      <p>
        Refresh-сессии сотрудника будут отозваны, он больше не сможет войти. Ранее выданный доступ
        действует до истечения текущего токена. Доступ можно восстановить позже.
      </p>
      <div class="dialog-actions">
        <button autofocus class="button secondary" :disabled="busy" @click="disableDialog = false">
          Оставить доступ
        </button>
        <button class="button danger" :disabled="busy || !online" @click="changeActivity">
          {{ busy ? 'Сохраняем…' : 'Отключить' }}
        </button>
      </div>
    </Dialog>
    <Dialog
      :visible="leaveDialog"
      modal
      class="cancel-dialog"
      header="Покинуть карточку?"
      :draggable="false"
      :pt="dialogPt"
      @update:visible="!$event && confirmLeave(false)"
    >
      <p>
        {{
          busy
            ? 'Запрос уже отправлен. Уход со страницы не отменит его; результат можно проверить в списке сотрудников.'
            : 'Несохранённые поля будут потеряны. Пароль не сохраняется в черновике.'
        }}
      </p>
      <div class="dialog-actions">
        <button autofocus class="button secondary" @click="confirmLeave(false)">Остаться</button
        ><button class="button primary" @click="confirmLeave(true)">Покинуть карточку</button>
      </div>
    </Dialog>
  </template>
  <p v-else class="notice warning" role="status">
    Управление сотрудниками доступно менеджеру после проверки профиля.
  </p>
</template>

<style scoped>
.employee-form {
  display: grid;
  gap: 20px;
  max-width: var(--form-max-width);
}
.form-section {
  display: grid;
  gap: 20px;
  padding: 28px;
}
.form-section h2 {
  font-size: 22px;
  line-height: 30px;
}
.form-section > .badge,
.form-section > .button {
  justify-self: start;
}
.form-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}
.notice .form-actions {
  margin-top: 12px;
}
.password-form {
  display: grid;
  gap: 20px;
}
@media (max-width: 767px) {
  .form-section {
    padding: 20px;
  }
  .form-actions > .button {
    width: 100%;
  }
}
</style>
