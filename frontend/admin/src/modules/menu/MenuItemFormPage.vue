<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import Dialog from 'primevue/dialog'
import { ArrowLeft, Archive, ArchiveRestore, Pencil, Plus } from '@lucide/vue'
import { useSessionStore } from '../auth/session'
import { useClock } from '../../app/query'
import { errorMessage } from '../../shared/api/errors'
import { formatMoney } from '../../shared/lib/format'
import {
  menuItemCreateSchema,
  menuItemUpdateSchema,
  menuModifierCreateSchema,
  menuModifierUpdateSchema,
  type MenuCategory,
  type MenuItem,
  type MenuItemCreate,
  type MenuModifier,
  type MenuModifierCreate,
  type ModifierType,
} from '../../shared/api/models'
import CategoryIcon from './CategoryIcon.vue'
import MenuFeedback from './MenuFeedback.vue'
import PhotoUploader from '../../shared/ui/PhotoUploader.vue'
import {
  MENU_CATEGORIES,
  buildMenuItemPatch,
  formatPriceForInput,
  normalizeDescription,
  parseCookingTimeInput,
  parsePriceInput,
  unicodeLength,
} from './menuForm'
import { useMenu } from './useMenu'
import { useMenuActions } from './useMenuActions'

const session = useSessionStore()
const route = useRoute()
const router = useRouter()
const menu = useMenu()
const actions = useMenuActions()
const { online } = useClock()

const isNew = computed(() => route.path === '/menu/new')
const itemId = computed(() => Number(route.params.itemId))
const baseline = ref<MenuItem | null>(null)

const name = ref('')
const category = ref<MenuCategory>('SHAWARMA')
const description = ref('')
const priceInput = ref('')
const cookingTimeInput = ref('5')
const fieldErrors = ref<Record<string, string>>({})

// Modifier creation / editing state (step 2 on /menu/:itemId)
const modifierName = ref('')
const modifierType = ref<ModifierType>('ADDON')
const modifierPriceInput = ref('')
const modifierErrors = ref<Record<string, string>>({})
const editingModifierId = ref<number | null>(null)

const archiveDialog = ref(false)
const leaveDialog = ref(false)
let decideLeave: ((leave: boolean) => void) | undefined
let allowLeave = false

const latest = computed(() => menu.data.value?.find((item) => item.id === itemId.value))
const createCommand = computed(() =>
  isNew.value ? actions.state.pending.find((entry) => entry.kind === 'create-item') : undefined,
)
const updateCommand = computed(() =>
  !isNew.value
    ? actions.state.pending.find(
        (entry) => entry.kind === 'update-item' && entry.itemId === itemId.value,
      )
    : undefined,
)
const createModifierCommand = computed(() =>
  !isNew.value
    ? actions.state.pending.find(
        (entry) => entry.kind === 'create-modifier' && entry.itemId === itemId.value,
      )
    : undefined,
)
const updateModifierCommand = computed(() =>
  !isNew.value && editingModifierId.value !== null
    ? actions.state.pending.find(
        (entry) =>
          entry.kind === 'update-modifier' &&
          entry.itemId === itemId.value &&
          entry.modifierId === editingModifierId.value,
      )
    : undefined,
)
const activeCommand = computed(
  () =>
    createCommand.value ??
    updateCommand.value ??
    createModifierCommand.value ??
    updateModifierCommand.value,
)

const busy = computed(() => actions.state.busyKey !== null)

const parsedPrice = computed(() =>
  parsePriceInput(priceInput.value, { min: 1, subject: 'dish' }),
)
const parsedCookingTime = computed(() => parseCookingTimeInput(cookingTimeInput.value))

const changes = computed(() => {
  if (!baseline.value) return {}
  return buildMenuItemPatch(baseline.value, {
    name: name.value,
    description: description.value,
    base_price: parsedPrice.value.ok ? parsedPrice.value.value : baseline.value.base_price,
    category: category.value,
    cooking_time: parsedCookingTime.value.ok
      ? parsedCookingTime.value.value
      : baseline.value.cooking_time,
  })
})

const itemDirty = computed(() => {
  if (isNew.value) {
    return !!(
      name.value ||
      description.value ||
      priceInput.value ||
      category.value !== 'SHAWARMA' ||
      cookingTimeInput.value !== '5'
    )
  }
  if (!baseline.value) return false
  return (
    Object.keys(changes.value).length > 0 ||
    priceInput.value !== formatPriceForInput(baseline.value.base_price) ||
    cookingTimeInput.value !== String(baseline.value.cooking_time)
  )
})

const modifierDirty = computed(
  () => !!(modifierName.value || (modifierType.value === 'ADDON' && modifierPriceInput.value)),
)
const dirty = computed(() => itemDirty.value || modifierDirty.value)

const canSubmitItem = computed(
  () =>
    !busy.value &&
    online.value &&
    (!createCommand.value || actions.state.retryAllowed === createCommand.value.key) &&
    !updateCommand.value,
)

const canSubmitModifier = computed(() => {
  if (busy.value || !online.value || !baseline.value) return false
  if (editingModifierId.value !== null) return !updateModifierCommand.value
  return (
    !createModifierCommand.value || actions.state.retryAllowed === createModifierCommand.value.key
  )
})

const backToList = computed(() => ({
  path: '/menu',
  query: {
    q: route.query.q,
    category: route.query.category,
    tab: route.query.tab,
  },
}))

const changedRemotely = computed(() => {
  if (!baseline.value || !latest.value) return false
  return (
    baseline.value.name !== latest.value.name ||
    (baseline.value.description ?? null) !== (latest.value.description ?? null) ||
    baseline.value.base_price !== latest.value.base_price ||
    baseline.value.category !== latest.value.category ||
    baseline.value.cooking_time !== latest.value.cooking_time ||
    baseline.value.is_archived !== latest.value.is_archived
  )
})

const nameCount = computed(() => unicodeLength(name.value))
const modifierNameCount = computed(() => unicodeLength(modifierName.value))

const dialogPt = {
  mask: { class: 'dialog-mask' },
  header: { class: 'dialog-header' },
  title: { class: 'dialog-title', style: { minWidth: '0', overflowWrap: 'anywhere' } },
  content: { class: 'dialog-content' },
  pcCloseButton: { root: { class: 'icon-button' } },
}

function cloneMenuItem(item: MenuItem): MenuItem {
  return {
    ...item,
    modifiers: item.modifiers.map((modifier) => ({ ...modifier })),
  }
}

function install(item: MenuItem) {
  baseline.value = cloneMenuItem(item)
  name.value = item.name
  category.value = item.category
  description.value = item.description ?? ''
  priceInput.value = formatPriceForInput(item.base_price)
  cookingTimeInput.value = String(item.cooking_time)
  fieldErrors.value = {}
}

function resetModifierForm() {
  editingModifierId.value = null
  modifierName.value = ''
  modifierType.value = 'ADDON'
  modifierPriceInput.value = ''
  modifierErrors.value = {}
}

function reset() {
  baseline.value = null
  name.value = ''
  category.value = 'SHAWARMA'
  description.value = ''
  priceInput.value = ''
  cookingTimeInput.value = '5'
  fieldErrors.value = {}
  archiveDialog.value = false
  allowLeave = false
  resetModifierForm()

  const pendingCreate = createCommand.value
  if (isNew.value && pendingCreate && pendingCreate.kind === 'create-item') {
    name.value = pendingCreate.desired.name ?? ''
    category.value = pendingCreate.desired.category ?? 'SHAWARMA'
    description.value = pendingCreate.desired.description ?? ''
    if (pendingCreate.desired.base_price !== undefined) {
      priceInput.value = formatPriceForInput(pendingCreate.desired.base_price)
    }
    if (pendingCreate.desired.cooking_time !== undefined) {
      cookingTimeInput.value = String(pendingCreate.desired.cooking_time)
    }
  }
  if (!isNew.value && latest.value) {
    install(latest.value)
    const pendingMod = createModifierCommand.value
    if (pendingMod && pendingMod.kind === 'create-modifier') {
      modifierName.value = pendingMod.desired.name ?? ''
      modifierType.value = pendingMod.desired.type ?? 'ADDON'
      if (pendingMod.desired.price !== undefined) {
        modifierPriceInput.value = formatPriceForInput(pendingMod.desired.price)
      }
    }
  }
}

watch(() => route.path, reset, { immediate: true })
watch(latest, (item) => {
  if (!isNew.value && item) {
    if (!baseline.value) {
      install(item)
    } else if (!itemDirty.value && !changedRemotely.value) {
      // Keep modifiers and photo in sync when updated without clobbering item draft.
      baseline.value = cloneMenuItem(item)
    } else {
      baseline.value.photo = item.photo ? { ...item.photo } : null
      // Availability is managed separately, even while the manager has an unsaved draft.
      baseline.value.is_available = item.is_available
      const availability = new Map(item.modifiers.map((mod) => [mod.id, mod.is_available]))
      for (const modifier of baseline.value.modifiers) {
        modifier.is_available = availability.get(modifier.id) ?? modifier.is_available
      }
    }
  }
})
watch(modifierType, (type) => {
  if (type === 'EXCLUSION') {
    modifierPriceInput.value = '0'
    delete modifierErrors.value.price
  } else if (modifierPriceInput.value === '0') {
    modifierPriceInput.value = ''
  }
})
watch(
  () => session.canManage,
  (allowed) => {
    if (!allowed) archiveDialog.value = false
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
  decideLeave?.(true)
  window.removeEventListener('beforeunload', beforeUnload)
})

async function focusError(containerSelector: string) {
  await nextTick()
  document.querySelector<HTMLElement>(`${containerSelector} [aria-invalid="true"]`)?.focus()
}

async function saveItem() {
  if (!canSubmitItem.value || !session.canManage) return
  fieldErrors.value = {}

  const price = parsePriceInput(priceInput.value, { min: 1, subject: 'dish' })
  const time = parseCookingTimeInput(cookingTimeInput.value)
  if (!price.ok) fieldErrors.value.base_price = price.error
  if (!time.ok) fieldErrors.value.cooking_time = time.error

  const candidate = {
    name: name.value,
    description: normalizeDescription(description.value),
    base_price: price.ok ? price.value : 1,
    category: category.value,
    cooking_time: time.ok ? time.value : 1,
  }

  if (isNew.value) {
    const parsed = menuItemCreateSchema.safeParse(candidate)
    if (!parsed.success) {
      for (const issue of parsed.error.issues) {
        const key = String(issue.path[0] ?? 'form')
        if (!fieldErrors.value[key]) fieldErrors.value[key] = issue.message
      }
      await focusError('.menu-item-form')
      return
    }
    if (Object.keys(fieldErrors.value).length) {
      await focusError('.menu-item-form')
      return
    }
    priceInput.value = price.ok ? price.normalized : priceInput.value
    const created = await actions.createItem(parsed.data as MenuItemCreate)
    if (created) {
      allowLeave = true
      await router.replace({
        path: `/menu/${created.id}`,
        query: { ...backToList.value.query, created: '1' },
      })
    }
  } else if (baseline.value) {
    if (Object.keys(fieldErrors.value).length) {
      await focusError('.menu-item-form')
      return
    }
    const patch = changes.value
    if (!Object.keys(patch).length) return
    const parsed = menuItemUpdateSchema.safeParse(patch)
    if (!parsed.success) {
      for (const issue of parsed.error.issues) {
        const key = String(issue.path[0] ?? 'form')
        if (!fieldErrors.value[key]) fieldErrors.value[key] = issue.message
      }
      await focusError('.menu-item-form')
      return
    }
    priceInput.value = price.ok ? price.normalized : priceInput.value
    const updated = await actions.updateItem(baseline.value, patch)
    if (updated) install(updated)
  }
}

function startEditModifier(modifier: MenuModifier) {
  editingModifierId.value = modifier.id
  modifierName.value = modifier.name
  modifierType.value = modifier.type
  modifierPriceInput.value =
    modifier.type === 'EXCLUSION' ? '0' : formatPriceForInput(modifier.price)
  modifierErrors.value = {}
}

async function saveModifier() {
  if (!canSubmitModifier.value || !baseline.value || !session.canManage) return
  modifierErrors.value = {}

  const price =
    modifierType.value === 'EXCLUSION'
      ? ({ ok: true, value: 0, normalized: '0' } as const)
      : parsePriceInput(modifierPriceInput.value, { min: 0, subject: 'addon' })
  if (!price.ok) modifierErrors.value.price = price.error

  if (editingModifierId.value !== null) {
    const existing = baseline.value.modifiers.find((mod) => mod.id === editingModifierId.value)
    if (!existing) {
      resetModifierForm()
      return
    }
    const patch = {
      ...(modifierName.value !== existing.name ? { name: modifierName.value } : {}),
      ...(modifierType.value !== existing.type ? { type: modifierType.value } : {}),
      ...(price.ok && price.value !== existing.price ? { price: price.value } : {}),
    }
    if (!Object.keys(patch).length && !Object.keys(modifierErrors.value).length) {
      resetModifierForm()
      return
    }
    const parsed = menuModifierUpdateSchema.safeParse(patch)
    if (!parsed.success) {
      for (const issue of parsed.error.issues) {
        const key = String(issue.path[0] ?? 'form')
        if (!modifierErrors.value[key]) modifierErrors.value[key] = issue.message
      }
      await focusError('.modifier-form')
      return
    }
    if (Object.keys(modifierErrors.value).length) {
      await focusError('.modifier-form')
      return
    }
    const updated = await actions.editModifier(baseline.value.id, existing, patch)
    if (updated) {
      if (latest.value) baseline.value = cloneMenuItem(latest.value)
      resetModifierForm()
    }
    return
  }

  const candidate = {
    name: modifierName.value,
    type: modifierType.value,
    price: price.ok ? price.value : 0,
  }
  const parsed = menuModifierCreateSchema.safeParse(candidate)
  if (!parsed.success) {
    for (const issue of parsed.error.issues) {
      const key = String(issue.path[0] ?? 'form')
      if (!modifierErrors.value[key]) modifierErrors.value[key] = issue.message
    }
    await focusError('.modifier-form')
    return
  }
  if (Object.keys(modifierErrors.value).length) {
    await focusError('.modifier-form')
    return
  }
  const created = await actions.addModifier(baseline.value.id, parsed.data as MenuModifierCreate)
  if (created) {
    if (latest.value) baseline.value = cloneMenuItem(latest.value)
    resetModifierForm()
  }
}

async function toggleArchive() {
  if (!baseline.value || busy.value || !online.value || updateCommand.value || itemDirty.value)
    return
  const updated = await actions.updateItem(baseline.value, {
    is_archived: !baseline.value.is_archived,
  })
  if (updated) install(updated)
  archiveDialog.value = false
}

function keepDraft() {
  if (latest.value) baseline.value = cloneMenuItem(latest.value)
}
</script>

<template>
  <template v-if="session.canManage">
    <RouterLink class="text-button" :to="backToList"><ArrowLeft :size="18" />К меню</RouterLink>

    <header class="page-heading">
      <div class="heading-with-icon">
        <CategoryIcon :category="category" :photo="baseline?.photo ?? null" :size="56" />
        <div>
          <p class="eyebrow">МЕНЮ ТОЧКИ</p>
          <h1>{{ isNew ? 'Новое блюдо' : baseline?.name || 'Карточка блюда' }}</h1>
          <p class="muted">
            {{
              isNew
                ? 'Заполните карточку блюда, а затем добавьте добавки и исключения.'
                : 'Параметры блюда, модификаторы и архивный статус.'
            }}
          </p>
        </div>
      </div>
      <div v-if="!isNew && baseline" class="status-pills">
        <span class="badge" :class="baseline.is_available ? 'success' : 'warning'">
          <span class="status-dot" />{{ baseline.is_available ? 'Доступно' : 'В стоп-листе' }}
        </span>
        <span class="badge" :class="baseline.is_archived ? 'neutral' : 'info'">
          {{ baseline.is_archived ? 'В архиве' : 'В основном меню' }}
        </span>
      </div>
    </header>

    <div class="menu-editor">
      <MenuFeedback :actions="actions" :command="activeCommand" />

      <p
        v-if="!isNew && route.query.created === '1' && !actions.feedback.message && !actions.feedback.failure"
        class="notice success"
        role="status"
      >
        Блюдо создано и доступно клиентам. Теперь можно добавить добавки и исключения ниже.
      </p>

      <p v-if="!online" class="notice warning" role="status">
        Нет связи. Изменения можно сохранить после подключения и проверки меню.
      </p>
      <p v-if="menu.isError.value" class="notice danger" role="alert">
        {{ errorMessage(menu.error.value, 'menu') }}
        <button class="text-button" :disabled="menu.isFetching.value" @click="menu.refetch()">
          Обновить меню
        </button>
      </p>

      <div
        v-if="!isNew && menu.isPending.value"
        class="surface skeleton"
        aria-label="Загружаем блюдо"
      />
      <p v-else-if="!isNew && menu.data.value && !latest" class="notice warning">
        Блюдо не найдено в вашей точке. Вернитесь к списку меню.
      </p>

      <template v-if="isNew || (baseline && latest)">
        <div v-if="changedRemotely && latest" class="notice warning" role="status">
          <strong>Данные блюда изменились</strong>
          <p>
            Другой менеджер обновил позицию «{{ latest.name }}» ({{ formatMoney(latest.base_price) }},
            {{ latest.cooking_time }} мин). Ваши несохранённые поля сохранены.
          </p>
          <div class="form-actions">
            <button class="button secondary" type="button" :disabled="busy" @click="install(latest)">
              Принять актуальные значения
            </button>
            <button class="button secondary" type="button" :disabled="busy" @click="keepDraft">
              Оставить мои изменения
            </button>
          </div>
        </div>

        <form class="surface form-section menu-item-form" novalidate @submit.prevent="saveItem">
          <h2>Основное</h2>

          <div class="field">
            <div class="label-row">
              <label for="dish-name">Название блюда</label>
              <span class="small-label numeric">{{ nameCount }} / 150</span>
            </div>
            <input
              id="dish-name"
              v-model="name"
              class="input"
              placeholder="Например: Шаурма классическая"
              autocomplete="off"
              :disabled="busy || (!!createCommand && !canSubmitItem)"
              :aria-invalid="!!fieldErrors.name"
              aria-describedby="dish-name-hint dish-name-error"
            />
            <span id="dish-name-hint" class="small-label"
              >От 1 до 150 символов. Пробелы по краям сохраняются.</span
            >
            <span v-if="fieldErrors.name" id="dish-name-error" class="field-error">{{
              fieldErrors.name
            }}</span>
          </div>

          <fieldset class="field category-fieldset">
            <legend>Категория</legend>
            <div class="category-grid" role="radiogroup" aria-label="Категория блюда">
              <label
                v-for="option in MENU_CATEGORIES"
                :key="option.value"
                class="category-card"
                :class="{ selected: category === option.value }"
              >
                <input
                  v-model="category"
                  type="radio"
                  name="dish-category"
                  :value="option.value"
                  :disabled="busy || (!!createCommand && !canSubmitItem)"
                />
                <CategoryIcon :category="option.value" :size="44" />
                <span class="category-card-text">
                  <strong>{{ option.label }}</strong>
                  <span class="small-label">{{ option.hint }}</span>
                </span>
              </label>
            </div>
            <span v-if="fieldErrors.category" class="field-error">{{ fieldErrors.category }}</span>
          </fieldset>

          <div class="field">
            <div class="label-row">
              <label for="dish-description">Описание</label>
              <span class="small-label">необязательно</span>
            </div>
            <textarea
              id="dish-description"
              v-model="description"
              class="input"
              placeholder="Состав, соус, особенности подачи"
              :disabled="busy || (!!createCommand && !canSubmitItem)"
              :aria-invalid="!!fieldErrors.description"
              aria-describedby="dish-description-error"
            />
            <span v-if="fieldErrors.description" id="dish-description-error" class="field-error">{{
              fieldErrors.description
            }}</span>
          </div>

          <div class="section-divider" />

          <h2>Цена и приготовление</h2>
          <div class="two-columns">
            <div class="field">
              <label for="dish-price">Цена, ₽</label>
              <input
                id="dish-price"
                v-model="priceInput"
                class="input numeric"
                inputmode="decimal"
                placeholder="270"
                autocomplete="off"
                :disabled="busy || (!!createCommand && !canSubmitItem)"
                :aria-invalid="!!fieldErrors.base_price"
                aria-describedby="dish-price-hint dish-price-error"
              />
              <span id="dish-price-hint" class="small-label"
                >От 1 до 99 999 999,99 ₽. Можно через точку или запятую.</span
              >
              <span v-if="fieldErrors.base_price" id="dish-price-error" class="field-error">{{
                fieldErrors.base_price
              }}</span>
            </div>

            <div class="field">
              <label for="dish-cooking-time">Время приготовления, мин</label>
              <input
                id="dish-cooking-time"
                v-model="cookingTimeInput"
                class="input numeric"
                inputmode="numeric"
                placeholder="5"
                autocomplete="off"
                :disabled="busy || (!!createCommand && !canSubmitItem)"
                :aria-invalid="!!fieldErrors.cooking_time"
                aria-describedby="dish-time-hint dish-time-error"
              />
              <span id="dish-time-hint" class="small-label">Целое число от 1 минуты.</span>
              <span v-if="fieldErrors.cooking_time" id="dish-time-error" class="field-error">{{
                fieldErrors.cooking_time
              }}</span>
            </div>
          </div>

          <p v-if="isNew" class="notice info" role="note">
            После сохранения блюдо станет доступно клиентам. Фотографию, добавки и исключения можно
            настроить следующим шагом.
          </p>

          <p v-if="fieldErrors.form" class="field-error" role="alert">{{ fieldErrors.form }}</p>

          <div class="form-actions">
            <button
              class="button primary"
              type="submit"
              :disabled="!canSubmitItem || (!isNew && !itemDirty)"
            >
              {{
                busy && actions.state.busyKey === 'create-item'
                  ? 'Сохраняем…'
                  : isNew
                    ? 'Сохранить блюдо'
                    : 'Сохранить изменения'
              }}
            </button>
            <button
              v-if="!isNew && baseline"
              class="button secondary"
              type="button"
              :disabled="busy || !itemDirty"
              @click="install(baseline)"
            >
              Отменить изменения
            </button>
          </div>
        </form>

        <PhotoUploader
          v-if="!isNew && baseline"
          title="Фотография блюда"
          description="Обложка позиции для меню и клиентского каталога."
          :photo="baseline.photo"
          :busy="actions.photoBusy.value"
          :disabled="!online || !session.canManage"
          :error="actions.photoError.value"
          :notice="actions.photoNotice.value"
          :alt="baseline.name"
          @upload="actions.uploadPhoto(baseline.id, $event)"
          @remove="actions.removePhoto(baseline.id)"
        >
          <template #fallback>
            <CategoryIcon :category="baseline.category" :size="64" />
          </template>
        </PhotoUploader>

        <section v-if="!isNew && baseline" class="surface form-section" aria-labelledby="modifiers-title">
          <div class="section-header-row">
            <div>
              <h2 id="modifiers-title">Модификаторы</h2>
              <p class="muted">Добавки увеличивают стоимость заказа, исключения всегда стоят 0 ₽.</p>
            </div>
            <span class="badge neutral numeric">{{ baseline.modifiers.length }}</span>
          </div>

          <ul v-if="baseline.modifiers.length" class="modifier-list">
            <li v-for="modifier in baseline.modifiers" :key="modifier.id" class="modifier-row">
              <div class="modifier-main">
                <strong>{{ modifier.name }}</strong>
                <div class="modifier-badges">
                  <span
                    class="badge"
                    :class="modifier.type === 'ADDON' ? 'info' : 'warning'"
                  >
                    {{ modifier.type === 'ADDON' ? 'Добавка' : 'Исключение' }}
                  </span>
                  <span class="badge" :class="modifier.is_available ? 'success' : 'neutral'">
                    {{ modifier.is_available ? 'Доступен' : 'В стоп-листе' }}
                  </span>
                </div>
              </div>
              <span class="modifier-price numeric">
                {{ modifier.type === 'ADDON' ? `+${formatMoney(modifier.price)}` : formatMoney(0) }}
              </span>
              <button
                class="button secondary"
                type="button"
                :disabled="busy"
                :aria-label="`Изменить модификатор ${modifier.name}`"
                @click="startEditModifier(modifier)"
              >
                <Pencil :size="16" />Изменить
              </button>
            </li>
          </ul>
          <p v-else class="notice neutral">
            У этого блюда пока нет добавок и исключений. Добавьте первый модификатор ниже.
          </p>

          <form class="modifier-form" novalidate @submit.prevent="saveModifier">
            <h3>{{ editingModifierId !== null ? 'Редактирование модификатора' : 'Новый модификатор' }}</h3>

            <div class="modifier-type-switch" role="radiogroup" aria-label="Тип модификатора">
              <label class="type-pill" :class="{ selected: modifierType === 'ADDON' }">
                <input
                  v-model="modifierType"
                  type="radio"
                  name="modifier-type"
                  value="ADDON"
                  :disabled="busy"
                />
                <span>Добавка</span>
              </label>
              <label class="type-pill" :class="{ selected: modifierType === 'EXCLUSION' }">
                <input
                  v-model="modifierType"
                  type="radio"
                  name="modifier-type"
                  value="EXCLUSION"
                  :disabled="busy"
                />
                <span>Исключение</span>
              </label>
            </div>

            <div class="two-columns">
              <div class="field">
                <div class="label-row">
                  <label for="modifier-name">Название модификатора</label>
                  <span class="small-label numeric">{{ modifierNameCount }} / 100</span>
                </div>
                <input
                  id="modifier-name"
                  v-model="modifierName"
                  class="input"
                  :placeholder="modifierType === 'ADDON' ? 'Например: Сыр' : 'Например: Без лука'"
                  autocomplete="off"
                  :disabled="busy"
                  :aria-invalid="!!modifierErrors.name"
                  aria-describedby="modifier-name-error"
                />
                <span v-if="modifierErrors.name" id="modifier-name-error" class="field-error">{{
                  modifierErrors.name
                }}</span>
              </div>

              <div class="field">
                <label for="modifier-price">Цена, ₽</label>
                <input
                  id="modifier-price"
                  v-model="modifierPriceInput"
                  class="input numeric"
                  inputmode="decimal"
                  :placeholder="modifierType === 'EXCLUSION' ? '0' : '30'"
                  autocomplete="off"
                  :disabled="busy || modifierType === 'EXCLUSION'"
                  :aria-invalid="!!modifierErrors.price"
                  aria-describedby="modifier-price-hint modifier-price-error"
                />
                <span id="modifier-price-hint" class="small-label">
                  {{
                    modifierType === 'EXCLUSION'
                      ? 'Цена исключения должна быть 0 ₽.'
                      : 'От 0 до 99 999 999,99 ₽ с точностью до копеек.'
                  }}
                </span>
                <span v-if="modifierErrors.price" id="modifier-price-error" class="field-error">{{
                  modifierErrors.price
                }}</span>
              </div>
            </div>

            <div class="form-actions">
              <button class="button primary" type="submit" :disabled="!canSubmitModifier">
                <Plus v-if="editingModifierId === null" :size="18" />
                {{
                  busy
                    ? 'Сохраняем…'
                    : editingModifierId !== null
                      ? 'Сохранить модификатор'
                      : 'Добавить модификатор'
                }}
              </button>
              <button
                v-if="editingModifierId !== null"
                class="button secondary"
                type="button"
                :disabled="busy"
                @click="resetModifierForm"
              >
                Отмена
              </button>
            </div>
          </form>
        </section>

        <section v-if="!isNew && baseline" class="surface form-section" aria-labelledby="archive-title">
          <h2 id="archive-title">Архив</h2>
          <p class="muted">
            {{
              baseline.is_archived
                ? 'Блюдо скрыто от клиентов, но сохраняется в меню и истории заказов. Его можно вернуть в каталог.'
                : 'Архивация скрывает блюдо из клиентского каталога, не удаляя его модификаторы и историю заказов.'
            }}
          </p>
          <p v-if="itemDirty" class="small-label">
            Сначала сохраните или отмените изменения карточки блюда.
          </p>
          <button
            class="button"
            :class="baseline.is_archived ? 'secondary' : 'secondary danger-text'"
            type="button"
            :disabled="busy || !!updateCommand || !online || itemDirty"
            @click="baseline.is_archived ? toggleArchive() : (archiveDialog = true)"
          >
            <ArchiveRestore v-if="baseline.is_archived" :size="18" />
            <Archive v-else :size="18" />
            {{ baseline.is_archived ? 'Восстановить из архива' : 'Убрать в архив' }}
          </button>
        </section>
      </template>
    </div>

    <Dialog
      :visible="archiveDialog"
      modal
      class="cancel-dialog"
      :header="`Убрать «${baseline?.name}» в архив?`"
      :closable="!busy"
      :close-on-escape="!busy"
      :draggable="false"
      :pt="dialogPt"
      @update:visible="!$event && !busy && (archiveDialog = false)"
    >
      <p>
        Блюдо скроется из клиентского каталога, а все его модификаторы сохранятся. Вы сможете
        восстановить его позже; текущее состояние в стоп-листе не изменится.
      </p>
      <div class="dialog-actions">
        <button autofocus class="button secondary" :disabled="busy" @click="archiveDialog = false">
          Оставить в меню
        </button>
        <button class="button danger" :disabled="busy || !online" @click="toggleArchive">
          {{ busy ? 'Сохраняем…' : 'Убрать в архив' }}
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
            ? 'Запрос уже отправлен. Уход со страницы не отменит его; результат можно проверить в меню.'
            : 'Изменения не сохранены. Выйти без сохранения?'
        }}
      </p>
      <div class="dialog-actions">
        <button autofocus class="button secondary" @click="confirmLeave(false)">Остаться</button>
        <button class="button primary" @click="confirmLeave(true)">Выйти без сохранения</button>
      </div>
    </Dialog>
  </template>
  <p v-else class="notice warning" role="status">
    Этот раздел доступен менеджеру точки.
  </p>
</template>

<style scoped>
.heading-with-icon {
  display: flex;
  align-items: center;
  gap: 16px;
  min-width: 0;
}
.status-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.menu-editor {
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
.form-section > .button {
  justify-self: start;
}
.label-row {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 12px;
}
.category-fieldset {
  margin: 0;
  padding: 0;
  border: 0;
}
.category-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.category-card {
  display: flex;
  align-items: center;
  gap: 12px;
  min-height: 72px;
  padding: 12px 14px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-control);
  background: var(--color-surface);
  cursor: pointer;
  font-weight: 400;
  transition:
    border-color var(--motion-fast),
    background-color var(--motion-fast);
}
.category-card:hover {
  border-color: var(--color-border-strong);
}
.category-card.selected {
  border-color: var(--color-text);
  background: var(--color-accent-soft);
}
.category-card:has(input:focus-visible) {
  outline: var(--focus-ring);
  outline-offset: 2px;
}
.category-card input {
  position: absolute;
  opacity: 0;
  width: 1px;
  height: 1px;
}
.category-card-text {
  display: grid;
  gap: 2px;
  min-width: 0;
}
.category-card-text strong {
  font-size: 15px;
  line-height: 20px;
}
.section-divider {
  height: 1px;
  background: var(--color-border);
}
.two-columns {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}
.form-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}
.notice .form-actions {
  margin-top: 12px;
}
.section-header-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.modifier-list {
  display: grid;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.modifier-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 12px 16px;
  padding: 14px 16px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-control);
  background: var(--color-bg);
}
.modifier-main {
  display: grid;
  gap: 6px;
  min-width: 0;
}
.modifier-main strong {
  overflow-wrap: anywhere;
}
.modifier-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.modifier-price {
  font-weight: 600;
  white-space: nowrap;
}
.modifier-form {
  display: grid;
  gap: 16px;
  padding-top: 20px;
  border-top: 1px solid var(--color-border);
}
.modifier-form h3 {
  font-size: 18px;
  line-height: 24px;
}
.modifier-type-switch {
  display: inline-grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px;
  width: fit-content;
  padding: 4px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-control);
  background: var(--color-bg);
}
.type-pill {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 44px;
  padding: 8px 16px;
  border-radius: 9px;
  color: var(--color-text-secondary);
  font-weight: 500;
  cursor: pointer;
}
.type-pill.selected {
  background: var(--color-surface);
  color: var(--color-text);
  font-weight: 600;
  box-shadow: 0 1px 2px rgb(36 37 40 / 8%);
}
.type-pill:has(input:focus-visible) {
  outline: var(--focus-ring);
  outline-offset: 2px;
}
.type-pill input {
  position: absolute;
  opacity: 0;
  width: 1px;
  height: 1px;
}
@media (max-width: 767px) {
  .form-section {
    padding: 20px;
  }
  .category-grid,
  .two-columns {
    grid-template-columns: minmax(0, 1fr);
  }
  .modifier-row {
    grid-template-columns: minmax(0, 1fr) auto;
  }
  .modifier-row > .button {
    grid-column: 1 / -1;
    width: 100%;
  }
  .modifier-type-switch {
    width: 100%;
  }
  .form-actions > .button {
    width: 100%;
  }
}
</style>
