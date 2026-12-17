<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import Dialog from 'primevue/dialog'
import { ArrowLeft, Sparkles, TicketPercent } from '@lucide/vue'
import { useSessionStore } from '../auth/session'
import { useClock } from '../../app/query'
import { normalizePromoCode } from '../../shared/api/models'
import { formatMoney } from '../../shared/lib/format'
import PromoFeedback from './PromoFeedback.vue'
import {
  buildPromoCreatePayload,
  createEmptyPromoDraft,
  formatPromoValidity,
  generatePromoCodeSuggestion,
  parseUfaDateTimeInput,
} from './promoForm'
import { usePromoActions } from './usePromoActions'

const session = useSessionStore()
const route = useRoute()
const router = useRouter()
const actions = usePromoActions()
const { online } = useClock()

const draft = reactive(createEmptyPromoDraft())
const fieldErrors = ref<Record<string, string>>({})
const leaveDialog = ref(false)
let decideLeave: ((leave: boolean) => void) | undefined
let allowLeave = false

const dialogPt = {
  mask: { class: 'dialog-mask' },
  header: { class: 'dialog-header' },
  title: { class: 'dialog-title', style: { minWidth: '0', overflowWrap: 'anywhere' } },
  content: { class: 'dialog-content' },
  pcCloseButton: { root: { class: 'icon-button' } },
}

const command = computed(() =>
  actions.state.pending.find((item) => item.kind === 'create'),
)
const busy = computed(() => actions.state.busyKey !== null)
const canSubmit = computed(
  () =>
    !busy.value &&
    online.value &&
    (!command.value || actions.state.retryAllowed === command.value.key),
)

const dirty = computed(
  () =>
    draft.code !== '' ||
    draft.discount_type !== 'PERCENT' ||
    draft.discount_value !== '10' ||
    draft.audienceMode !== 'all' ||
    draft.user_id !== '' ||
    draft.usageMode !== 'unlimited' ||
    draft.max_uses !== '' ||
    draft.once_per_user ||
    draft.starts_at !== '' ||
    draft.expires_at !== '',
)

const backToList = computed(() => ({
  path: '/promos',
  query: { q: route.query.q, status: route.query.status },
}))

const normalizedPreviewCode = computed(() => normalizePromoCode(draft.code) || 'PROMOCODE')

const previewDiscount = computed(() => {
  const num = Number(draft.discount_value.trim().replace(',', '.'))
  if (!Number.isFinite(num) || num <= 0) {
    return draft.discount_type === 'PERCENT' ? '−0%' : '−0 ₽'
  }
  if (draft.discount_type === 'PERCENT') {
    return `−${Number.isInteger(num) ? num : num.toLocaleString('ru-RU', { maximumFractionDigits: 2 })}%`
  }
  return `−${formatMoney(num)}`
})

const previewUsage = computed(() => {
  if (draft.usageMode === 'once') return 'Одноразовый (1 использование)'
  if (draft.usageMode === 'limited') {
    const uses = Number(draft.max_uses)
    return Number.isInteger(uses) && uses >= 1 ? `Лимит: ${uses} использований` : 'Укажите лимит'
  }
  return 'Без общего лимита'
})

const previewValidity = computed(() =>
  formatPromoValidity({
    starts_at: parseUfaDateTimeInput(draft.starts_at),
    expires_at: parseUfaDateTimeInput(draft.expires_at),
  }),
)

watch(
  () => actions.state.failureCode,
  (code) => {
    if (code === 'PROMO_CODE_ALREADY_EXISTS') {
      fieldErrors.value = {
        ...fieldErrors.value,
        code: 'Такой промокод уже выпущен на платформе. Придумайте другой код.',
      }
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

const beforeUnload = (event: BeforeUnloadEvent) => {
  if (!dirty.value) return
  event.preventDefault()
  event.returnValue = ''
}
window.addEventListener('beforeunload', beforeUnload)
onBeforeUnmount(() => {
  decideLeave?.(true)
  window.removeEventListener('beforeunload', beforeUnload)
})

function applySuggestion() {
  draft.code = generatePromoCodeSuggestion()
  delete fieldErrors.value.code
}

async function focusError() {
  await nextTick()
  document.querySelector<HTMLElement>('.promo-form [aria-invalid="true"]')?.focus()
}

async function submit() {
  if (!canSubmit.value || !session.canManage) return
  fieldErrors.value = {}
  const built = buildPromoCreatePayload(draft)
  if (!built.ok) {
    fieldErrors.value = built.errors
    void focusError()
    return
  }
  const created = await actions.create(built.data)
  if (!created) {
    void focusError()
    return
  }
  allowLeave = true
  await router.push(backToList.value)
}
</script>

<template>
  <template v-if="session.canManage">
    <RouterLink class="back-link" :to="backToList"
      ><ArrowLeft :size="18" />К списку промокодов</RouterLink
    >

    <header class="page-heading">
      <div>
        <p class="eyebrow">НОВЫЙ ПРОМОКОД</p>
        <h1>Создать промокод</h1>
        <p class="muted">Код действует только на заказы вашей точки и сразу готов к применению.</p>
      </div>
    </header>

    <PromoFeedback :actions="actions" :command="command" />

    <div class="promo-create-layout">
      <form class="surface promo-form" novalidate @submit.prevent="submit">
        <div class="field">
          <div class="field-header">
            <label for="promo-code">Код промокода</label>
            <button type="button" class="text-button" @click="applySuggestion">
              <Sparkles :size="15" />Сгенерировать
            </button>
          </div>
          <input
            id="promo-code"
            v-model="draft.code"
            class="input promo-code-input"
            type="text"
            placeholder="SHAWARMA10"
            maxlength="32"
            autocomplete="off"
            :aria-invalid="!!fieldErrors.code"
            :aria-describedby="fieldErrors.code ? 'promo-code-error' : 'promo-code-hint'"
            @input="delete fieldErrors.code"
          />
          <p id="promo-code-hint" class="small-label">
            От 3 до 32 латинских букв, цифр, дефисов или подчёркиваний. Регистр приводится к
            верхнему.
          </p>
          <p v-if="fieldErrors.code" id="promo-code-error" class="field-error" role="alert">
            {{ fieldErrors.code }}
          </p>
        </div>

        <div class="promo-discount-grid">
          <div class="field">
            <label for="promo-type">Тип скидки</label>
            <div id="promo-type" class="segmented" role="group" aria-label="Тип скидки">
              <button
                type="button"
                :class="{ selected: draft.discount_type === 'PERCENT' }"
                :aria-pressed="draft.discount_type === 'PERCENT'"
                @click="
                  () => {
                    draft.discount_type = 'PERCENT'
                    delete fieldErrors.discount_value
                  }
                "
              >
                Процент (%)
              </button>
              <button
                type="button"
                :class="{ selected: draft.discount_type === 'FIXED' }"
                :aria-pressed="draft.discount_type === 'FIXED'"
                @click="
                  () => {
                    draft.discount_type = 'FIXED'
                    delete fieldErrors.discount_value
                  }
                "
              >
                Сумма (₽)
              </button>
            </div>
          </div>

          <div class="field">
            <label for="promo-value">
              {{ draft.discount_type === 'PERCENT' ? 'Размер скидки, %' : 'Размер скидки, ₽' }}
            </label>
            <input
              id="promo-value"
              v-model="draft.discount_value"
              class="input numeric"
              type="text"
              inputmode="decimal"
              :placeholder="draft.discount_type === 'PERCENT' ? '10' : '100'"
              :aria-invalid="!!fieldErrors.discount_value"
              :aria-describedby="fieldErrors.discount_value ? 'promo-value-error' : undefined"
              @input="delete fieldErrors.discount_value"
            />
            <p
              v-if="fieldErrors.discount_value"
              id="promo-value-error"
              class="field-error"
              role="alert"
            >
              {{ fieldErrors.discount_value }}
            </p>
          </div>
        </div>

        <fieldset class="promo-fieldset">
          <legend>Кому доступен</legend>
          <div class="segmented" role="group" aria-label="Получатели промокода">
            <button
              type="button"
              :class="{ selected: draft.audienceMode === 'all' }"
              :aria-pressed="draft.audienceMode === 'all'"
              @click="
                () => {
                  draft.audienceMode = 'all'
                  delete fieldErrors.user_id
                }
              "
            >
              Всем клиентам
            </button>
            <button
              type="button"
              :class="{ selected: draft.audienceMode === 'user' }"
              :aria-pressed="draft.audienceMode === 'user'"
              @click="draft.audienceMode = 'user'"
            >
              Конкретному клиенту
            </button>
          </div>

          <div v-if="draft.audienceMode === 'user'" class="field nested-field">
            <label for="promo-user-id">ID клиента</label>
            <input
              id="promo-user-id"
              v-model="draft.user_id"
              class="input numeric"
              type="text"
              inputmode="numeric"
              placeholder="Например: 42"
              :aria-invalid="!!fieldErrors.user_id"
              :aria-describedby="fieldErrors.user_id ? 'promo-user-error' : undefined"
              @input="delete fieldErrors.user_id"
            />
            <p v-if="fieldErrors.user_id" id="promo-user-error" class="field-error" role="alert">
              {{ fieldErrors.user_id }}
            </p>
          </div>
        </fieldset>

        <fieldset class="promo-fieldset">
          <legend>Общий лимит использований</legend>
          <div class="segmented" role="group" aria-label="Лимит использований">
            <button
              type="button"
              :class="{ selected: draft.usageMode === 'unlimited' }"
              :aria-pressed="draft.usageMode === 'unlimited'"
              @click="
                () => {
                  draft.usageMode = 'unlimited'
                  delete fieldErrors.max_uses
                }
              "
            >
              Без лимита
            </button>
            <button
              type="button"
              :class="{ selected: draft.usageMode === 'once' }"
              :aria-pressed="draft.usageMode === 'once'"
              @click="
                () => {
                  draft.usageMode = 'once'
                  delete fieldErrors.max_uses
                }
              "
            >
              Одноразовый (1)
            </button>
            <button
              type="button"
              :class="{ selected: draft.usageMode === 'limited' }"
              :aria-pressed="draft.usageMode === 'limited'"
              @click="draft.usageMode = 'limited'"
            >
              Свой лимит
            </button>
          </div>

          <div v-if="draft.usageMode === 'limited'" class="field nested-field">
            <label for="promo-max-uses">Максимум использований</label>
            <input
              id="promo-max-uses"
              v-model="draft.max_uses"
              class="input numeric"
              type="text"
              inputmode="numeric"
              placeholder="Например: 50"
              :aria-invalid="!!fieldErrors.max_uses"
              :aria-describedby="fieldErrors.max_uses ? 'promo-max-uses-error' : undefined"
              @input="delete fieldErrors.max_uses"
            />
            <p
              v-if="fieldErrors.max_uses"
              id="promo-max-uses-error"
              class="field-error"
              role="alert"
            >
              {{ fieldErrors.max_uses }}
            </p>
          </div>
          <label class="promo-account-limit">
            <input v-model="draft.once_per_user" type="checkbox" :disabled="busy" />
            Один раз на аккаунт
          </label>
          <p v-if="draft.once_per_user" class="small-label">
            Даже если заказ отменён, тот же клиент не сможет применить код снова.
          </p>
        </fieldset>

        <fieldset class="promo-fieldset">
          <legend>Срок действия (по Уфе, UTC+05:00)</legend>
          <p class="small-label">
            Оставьте пустым, если ограничение по времени не нужно. Дата начала включается, дата
            окончания — нет.
          </p>
          <div class="promo-dates-grid">
            <div class="field">
              <div class="field-header">
                <label for="promo-starts-at">Начало действия</label>
                <button
                  v-if="draft.starts_at"
                  type="button"
                  class="text-button"
                  @click="
                    () => {
                      draft.starts_at = ''
                      delete fieldErrors.starts_at
                      delete fieldErrors.expires_at
                    }
                  "
                >
                  Очистить
                </button>
              </div>
              <input
                id="promo-starts-at"
                v-model="draft.starts_at"
                class="input numeric"
                type="datetime-local"
                :aria-invalid="!!fieldErrors.starts_at"
                :aria-describedby="fieldErrors.starts_at ? 'promo-starts-error' : undefined"
                @input="
                  () => {
                    delete fieldErrors.starts_at
                    delete fieldErrors.expires_at
                  }
                "
              />
              <p
                v-if="fieldErrors.starts_at"
                id="promo-starts-error"
                class="field-error"
                role="alert"
              >
                {{ fieldErrors.starts_at }}
              </p>
            </div>

            <div class="field">
              <div class="field-header">
                <label for="promo-expires-at">Окончание действия</label>
                <button
                  v-if="draft.expires_at"
                  type="button"
                  class="text-button"
                  @click="
                    () => {
                      draft.expires_at = ''
                      delete fieldErrors.expires_at
                    }
                  "
                >
                  Очистить
                </button>
              </div>
              <input
                id="promo-expires-at"
                v-model="draft.expires_at"
                class="input numeric"
                type="datetime-local"
                :aria-invalid="!!fieldErrors.expires_at"
                :aria-describedby="fieldErrors.expires_at ? 'promo-expires-error' : undefined"
                @input="delete fieldErrors.expires_at"
              />
              <p
                v-if="fieldErrors.expires_at"
                id="promo-expires-error"
                class="field-error"
                role="alert"
              >
                {{ fieldErrors.expires_at }}
              </p>
            </div>
          </div>
        </fieldset>

        <div class="form-actions">
          <RouterLink class="button secondary" :to="backToList">Отмена</RouterLink>
          <button type="submit" class="button primary" :disabled="!canSubmit">
            {{ busy ? 'Выпускаем…' : 'Выпустить промокод' }}
          </button>
        </div>
      </form>

      <aside class="surface promo-preview" aria-label="Предпросмотр промокода">
        <div class="preview-header">
          <TicketPercent :size="20" />
          <span class="eyebrow">ПРЕДПРОСМОТР</span>
        </div>
        <div class="preview-ticket">
          <span class="preview-code numeric">{{ normalizedPreviewCode }}</span>
          <strong class="preview-discount numeric">{{ previewDiscount }}</strong>
        </div>
        <dl class="preview-summary">
          <div>
            <dt>Получатель</dt>
            <dd>
              {{
                draft.audienceMode === 'user'
                  ? draft.user_id.trim()
                    ? `Клиент #${draft.user_id.trim()}`
                    : 'Укажите ID клиента'
                  : 'Все клиенты'
              }}
            </dd>
          </div>
          <div>
            <dt>Использования</dt>
            <dd>{{ previewUsage }}{{ draft.once_per_user ? ' · Один раз на аккаунт' : '' }}</dd>
          </div>
          <div>
            <dt>Срок действия</dt>
            <dd>{{ previewValidity }}</dd>
          </div>
        </dl>
        <p class="small-label preview-note">
          После выпуска параметры кода изменить нельзя — устаревший промокод можно только отключить.
        </p>
      </aside>
    </div>

    <Dialog
      :visible="leaveDialog"
      modal
      header="Уйти со страницы?"
      :pt="dialogPt"
      @update:visible="(value) => { if (!value) confirmLeave(false) }"
    >
      <p>Несохранённые параметры промокода будут потеряны.</p>
      <div class="dialog-actions">
        <button type="button" class="button secondary" @click="confirmLeave(false)">Остаться</button>
        <button type="button" class="button primary" @click="confirmLeave(true)">Уйти</button>
      </div>
    </Dialog>
  </template>
  <p v-else class="notice warning" role="status">
    Этот раздел доступен менеджеру точки.
  </p>
</template>

<style scoped>
.promo-account-limit {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
}

.promo-create-layout {
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(260px, 1fr);
  align-items: start;
  gap: 24px;
}
.promo-form {
  display: grid;
  gap: 24px;
  padding: 24px;
}
.field-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.field-header .text-button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.promo-code-input {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  text-transform: uppercase;
  letter-spacing: 0.04em;
}
.promo-discount-grid,
.promo-dates-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.promo-fieldset {
  margin: 0;
  padding: 0;
  border: 0;
  display: grid;
  gap: 10px;
}
.promo-fieldset legend {
  font-size: 14px;
  font-weight: 600;
  color: var(--color-text);
  margin-bottom: 4px;
}
.segmented {
  display: inline-grid;
  grid-auto-flow: column;
  grid-auto-columns: minmax(0, 1fr);
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--color-border);
  border-radius: 14px;
  background: var(--color-surface-subtle);
  width: fit-content;
  max-width: 100%;
}
.segmented button {
  min-height: 40px;
  padding: 6px 14px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--color-text-secondary);
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
}
.segmented button.selected {
  background: var(--color-surface);
  color: var(--color-text);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(17, 24, 39, 0.08);
}
.nested-field {
  margin-top: 6px;
  max-width: 280px;
}
.form-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 12px;
  padding-top: 8px;
  border-top: 1px solid var(--color-border);
}
.promo-preview {
  display: grid;
  gap: 16px;
  padding: 24px;
  position: sticky;
  top: 24px;
}
.preview-header {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--color-text-secondary);
}
.preview-header .eyebrow {
  margin: 0;
}
.preview-ticket {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 16px;
  border: 1px dashed var(--color-border-strong);
  border-radius: 14px;
  background: var(--color-surface-subtle);
}
.preview-code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 16px;
  font-weight: 700;
  letter-spacing: 0.04em;
  overflow-wrap: anywhere;
}
.preview-discount {
  font-size: 22px;
  line-height: 28px;
  font-weight: 700;
  white-space: nowrap;
}
.preview-summary {
  display: grid;
  gap: 12px;
  margin: 0;
}
.preview-summary > div {
  display: grid;
  gap: 2px;
}
.preview-summary dt {
  font-size: 12px;
  line-height: 16px;
  color: var(--color-text-muted);
}
.preview-summary dd {
  margin: 0;
  font-size: 14px;
  line-height: 20px;
  color: var(--color-text);
}
.preview-note {
  color: var(--color-text-muted);
  border-top: 1px solid var(--color-border);
  padding-top: 12px;
}
@media (max-width: 959px) {
  .promo-create-layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .promo-preview {
    position: static;
  }
}
@media (max-width: 639px) {
  .promo-form,
  .promo-preview {
    padding: 20px;
  }
  .promo-discount-grid,
  .promo-dates-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .segmented {
    display: grid;
    grid-auto-flow: row;
    width: 100%;
  }
  .form-actions .button {
    width: 100%;
  }
}
</style>
