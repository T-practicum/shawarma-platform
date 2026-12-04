<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import Dialog from 'primevue/dialog'
import { ImagePlus, Trash2, Upload } from '@lucide/vue'
import type { Photo } from '../api/models'
import { photoDimensionsLabel, resolvePhotoUrl, validatePhotoFile } from '../lib/media'

const props = withDefaults(
  defineProps<{
    title: string
    description: string
    photo: Photo | null | undefined
    busy?: boolean
    disabled?: boolean
    error?: string
    notice?: string
    alt?: string
    removeLabel?: string
  }>(),
  {
    busy: false,
    disabled: false,
    error: '',
    notice: '',
    alt: '',
    removeLabel: 'Удалить фото',
  },
)

const emit = defineEmits<{
  upload: [file: File]
  remove: []
}>()

const inputRef = ref<HTMLInputElement | null>(null)
const localError = ref('')
const previewUrl = ref<string | null>(null)
const loadFailed = ref(false)
const dragging = ref(false)
const removeDialog = ref(false)

const remoteUrl = computed(() => resolvePhotoUrl(props.photo))
const displayedUrl = computed(() => previewUrl.value ?? (loadFailed.value ? null : remoteUrl.value))
const displayedDimensions = computed(() => photoDimensionsLabel(props.photo))

const dialogPt = {
  mask: { class: 'dialog-mask' },
  header: { class: 'dialog-header' },
  title: { class: 'dialog-title' },
  content: { class: 'dialog-content' },
  pcCloseButton: { root: { class: 'icon-button' } },
}

function revokePreview() {
  if (previewUrl.value) {
    URL.revokeObjectURL(previewUrl.value)
    previewUrl.value = null
  }
}

watch(
  () => props.photo?.url,
  () => {
    loadFailed.value = false
    revokePreview()
  },
)

watch(
  () => props.busy,
  (isBusy, wasBusy) => {
    if (wasBusy && !isBusy) {
      revokePreview()
    }
  },
)

onBeforeUnmount(revokePreview)

function openPicker() {
  if (props.disabled || props.busy) return
  inputRef.value?.click()
}

function handleFile(file: File | undefined) {
  if (!file || props.disabled || props.busy) return
  localError.value = ''
  const validation = validatePhotoFile(file)
  if (validation) {
    localError.value = validation
    return
  }
  revokePreview()
  previewUrl.value = URL.createObjectURL(file)
  loadFailed.value = false
  emit('upload', file)
}

function onInputChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  handleFile(file)
}

function onDrop(event: DragEvent) {
  dragging.value = false
  if (props.disabled || props.busy) return
  handleFile(event.dataTransfer?.files?.[0])
}

function confirmRemove() {
  removeDialog.value = false
  localError.value = ''
  emit('remove')
}
</script>

<template>
  <section class="surface photo-section" :aria-label="title">
    <div class="photo-header">
      <div>
        <h2>{{ title }}</h2>
        <p class="muted">{{ description }}</p>
      </div>
      <span v-if="photo && displayedDimensions" class="badge neutral numeric">
        {{ displayedDimensions }}
      </span>
    </div>

    <div
      class="photo-workspace"
      :class="{ dragging }"
      @dragover.prevent="dragging = !disabled && !busy"
      @dragleave="dragging = false"
      @drop.prevent="onDrop"
    >
      <div class="photo-frame">
        <img
          v-if="displayedUrl"
          :src="displayedUrl"
          :alt="alt"
          class="photo-image"
          @error="loadFailed = true"
        />
        <div v-else class="photo-fallback">
          <slot name="fallback">
            <ImagePlus :size="40" aria-hidden="true" />
          </slot>
          <span class="small-label">{{
            loadFailed ? 'Не удалось загрузить изображение' : 'Фото не загружено'
          }}</span>
        </div>
      </div>

      <div class="photo-controls">
        <p class="small-label">
          JPEG или PNG до 8 МБ и 24 Мп. Изображение автоматически приводится к JPEG (до 1600 px по
          длинной стороне).
        </p>

        <input
          ref="inputRef"
          type="file"
          class="sr-only"
          accept="image/jpeg,image/png,.jpg,.jpeg,.png"
          :disabled="disabled || busy"
          @change="onInputChange"
        />

        <div class="photo-actions">
          <button
            class="button secondary"
            type="button"
            :disabled="disabled || busy"
            @click="openPicker"
          >
            <Upload :size="18" />
            {{ busy ? 'Загружаем…' : photo ? 'Заменить фото' : 'Загрузить фото' }}
          </button>
          <button
            v-if="photo"
            class="button secondary danger-text"
            type="button"
            :disabled="disabled || busy"
            @click="removeDialog = true"
          >
            <Trash2 :size="18" />
            {{ removeLabel }}
          </button>
        </div>

        <p v-if="localError || error" class="field-error" role="alert">
          {{ localError || error }}
        </p>
        <p v-else-if="notice" class="notice success" role="status">
          {{ notice }}
        </p>
      </div>
    </div>

    <Dialog
      :visible="removeDialog"
      modal
      class="cancel-dialog"
      header="Удалить фотографию?"
      :closable="!busy"
      :close-on-escape="!busy"
      :draggable="false"
      :pt="dialogPt"
      @update:visible="!$event && !busy && (removeDialog = false)"
    >
      <p>
        Обложка будет снята с карточки. Вы сможете загрузить новое изображение в любой момент.
      </p>
      <div class="dialog-actions">
        <button autofocus class="button secondary" :disabled="busy" @click="removeDialog = false">
          Оставить фото
        </button>
        <button class="button danger" :disabled="busy || disabled" @click="confirmRemove">
          {{ busy ? 'Удаляем…' : 'Удалить фото' }}
        </button>
      </div>
    </Dialog>
  </section>
</template>

<style scoped>
.photo-section {
  display: grid;
  gap: 16px;
  padding: 28px;
}
.photo-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.photo-header h2 {
  font-size: 22px;
  line-height: 30px;
}
.photo-workspace {
  display: grid;
  grid-template-columns: 180px minmax(0, 1fr);
  align-items: center;
  gap: 20px;
  padding: 16px;
  border: 1px dashed var(--color-border-strong);
  border-radius: var(--radius-control);
  background: var(--color-bg);
  transition:
    border-color var(--motion-fast),
    background-color var(--motion-fast);
}
.photo-workspace.dragging {
  border-color: var(--color-link);
  background: var(--color-info-bg);
}
.photo-frame {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 180px;
  height: 135px;
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-control);
  background: var(--color-surface);
}
.photo-image {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.photo-fallback {
  display: grid;
  justify-items: center;
  gap: 8px;
  padding: 12px;
  text-align: center;
  color: var(--color-text-muted);
}
.photo-controls {
  display: grid;
  gap: 12px;
  min-width: 0;
}
.photo-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}
.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
  border: 0;
}
@media (max-width: 767px) {
  .photo-section {
    padding: 20px;
  }
  .photo-workspace {
    grid-template-columns: minmax(0, 1fr);
  }
  .photo-frame {
    width: 100%;
    height: 180px;
  }
  .photo-actions > .button {
    width: 100%;
  }
}
</style>
