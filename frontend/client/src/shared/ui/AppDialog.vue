<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, useId, watch } from 'vue'
import { X, LoaderCircle } from '@lucide/vue'
const open = defineModel<boolean>('open', { required: true })
withDefaults(defineProps<{ title: string; busy?: boolean; confirmLabel?: string; cancelLabel?: string }>(), { busy: false, confirmLabel: 'Подтвердить', cancelLabel: 'Оставить как есть' })
defineEmits<{ confirm: [] }>()
const dialog = ref<HTMLDialogElement>()
const titleId = useId()
let returnFocus: HTMLElement | null = null
watch(open, async (value) => {
  await nextTick()
  if (value && dialog.value && !dialog.value.open) {
    returnFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null
    dialog.value.showModal()
    dialog.value.querySelector<HTMLElement>('[data-dialog-initial-focus]')?.focus()
  } else if (!value && dialog.value?.open) dialog.value.close()
}, { immediate: true })
function close() { open.value = false; returnFocus?.focus() }
function backdrop(event: MouseEvent) {
  if (event.target !== dialog.value || !dialog.value) return
  const rect = dialog.value.getBoundingClientRect()
  if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) close()
}
onBeforeUnmount(() => { dialog.value?.close(); returnFocus?.focus() })
</script>

<template>
  <dialog ref="dialog" class="app-dialog" :aria-labelledby="titleId" @cancel.prevent="close" @close="close" @click="backdrop">
    <div class="app-dialog__header"><h2 :id="titleId">{{ title }}</h2><button type="button" class="icon-button" aria-label="Закрыть" @click="close"><X :size="22" aria-hidden="true" /></button></div>
    <div class="app-dialog__body"><slot /></div>
    <div class="app-dialog__actions"><slot name="actions"><button type="button" class="button button--secondary" data-dialog-initial-focus @click="close">{{ cancelLabel }}</button><button type="button" class="button button--primary" :disabled="busy" @click="$emit('confirm')"><LoaderCircle v-if="busy" class="spin" :size="20" aria-hidden="true" />{{ busy ? 'Выполняем…' : confirmLabel }}</button></slot></div>
  </dialog>
</template>
