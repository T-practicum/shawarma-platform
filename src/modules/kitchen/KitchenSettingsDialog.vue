<script setup lang="ts">
import Dialog from 'primevue/dialog'
import {
  CARD_SCALE_MAX,
  CARD_SCALE_MIN,
  CARD_SCALE_STEP,
  defaultKitchenDisplay,
} from './kitchenDisplay'

const visible = defineModel<boolean>('visible', { required: true })
const scale = defineModel<number>('scale', { required: true })
const singleColumn = defineModel<boolean>('singleColumn', { required: true })

function reset() {
  scale.value = defaultKitchenDisplay.scale
  singleColumn.value = defaultKitchenDisplay.singleColumn
}
</script>

<template>
  <Dialog
    v-model:visible="visible"
    class="p-dialog"
    header="Настройки карточек"
    modal
    :draggable="false"
    :pt="{
      mask: { class: 'dialog-mask' },
      header: { class: 'dialog-header' },
      title: { class: 'dialog-title' },
      content: { class: 'dialog-content' },
      pcCloseButton: { root: { class: 'icon-button' } },
    }"
  >
    <div class="display-settings">
      <div class="field">
        <div class="scale-heading">
          <label for="order-card-scale">Размер карточек</label>
          <span class="scale-value numeric" aria-hidden="true">{{ scale }} %</span>
        </div>
        <input
          id="order-card-scale"
          v-model.number="scale"
          type="range"
          class="scale-slider"
          :min="CARD_SCALE_MIN"
          :max="CARD_SCALE_MAX"
          :step="CARD_SCALE_STEP"
          :aria-valuetext="`${scale} %`"
          autofocus
        />
        <div class="scale-bounds small-label numeric" aria-hidden="true">
          <span>{{ CARD_SCALE_MIN }} %</span><span>{{ CARD_SCALE_MAX }} %</span>
        </div>
      </div>

      <div class="layout-setting">
        <label class="layout-choice" for="kitchen-single-column">
          <input
            id="kitchen-single-column"
            v-model="singleColumn"
            type="checkbox"
            aria-describedby="kitchen-layout-hint"
          />
          Одна колонка
        </label>
        <p id="kitchen-layout-hint" class="field-hint">
          Показывать заказы во вкладках по статусам даже на широком экране.
        </p>
      </div>
    </div>

    <div class="dialog-actions">
      <button type="button" class="button secondary" @click="reset">Сбросить</button>
      <button type="button" class="button primary" @click="visible = false">Готово</button>
    </div>
  </Dialog>
</template>

<style scoped>
.display-settings {
  display: grid;
  gap: var(--space-4);
}
.scale-heading,
.scale-bounds {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
}
.scale-value {
  font-weight: 600;
}
.scale-slider {
  width: 100%;
  min-height: 44px;
  margin: 0;
  accent-color: var(--color-link);
  cursor: pointer;
}
.layout-setting {
  padding: var(--space-2) var(--space-3) var(--space-3);
  border-radius: var(--radius-control);
  background: var(--color-surface-subtle);
}
.layout-choice {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  min-height: 44px;
  font-weight: 600;
  cursor: pointer;
}
.layout-choice input {
  width: 20px;
  height: 20px;
  margin: 0;
  accent-color: var(--color-link);
  cursor: pointer;
}
</style>
