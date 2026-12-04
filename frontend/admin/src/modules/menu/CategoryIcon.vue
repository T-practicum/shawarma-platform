<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Utensils } from '@lucide/vue'
import type { MenuCategory, Photo } from '../../shared/api/models'
import { resolvePhotoUrl } from '../../shared/lib/media'
import { categoryImageUrl, fallbackCategoryImageUrl } from './menuForm'

const props = withDefaults(
  defineProps<{
    category?: MenuCategory | null
    photo?: Photo | null
    size?: number
  }>(),
  { category: null, photo: null, size: 48 },
)

const photoUrl = computed(() => resolvePhotoUrl(props.photo))
const photoFailed = ref(false)
const src = ref(categoryImageUrl(props.category))
const failed = ref(false)
const triedFallback = ref(false)

watch(
  () => [props.category, photoUrl.value] as const,
  ([nextCategory]) => {
    photoFailed.value = false
    src.value = categoryImageUrl(nextCategory)
    failed.value = false
    triedFallback.value = false
  },
)

const activeSrc = computed(() => (!photoFailed.value && photoUrl.value ? photoUrl.value : src.value))
const isRealPhoto = computed(() => !photoFailed.value && !!photoUrl.value)

function onError() {
  if (isRealPhoto.value) {
    photoFailed.value = true
    return
  }
  if (!triedFallback.value) {
    triedFallback.value = true
    const fallback = fallbackCategoryImageUrl()
    if (src.value !== fallback) {
      src.value = fallback
      return
    }
  }
  failed.value = true
}
</script>

<template>
  <span class="category-thumb" :style="{ width: `${size}px`, height: `${size}px` }">
    <img
      v-if="!failed || isRealPhoto"
      :src="activeSrc"
      alt=""
      :width="size"
      :height="size"
      :class="{ 'photo-cover': isRealPhoto }"
      @error="onError"
    />
    <Utensils v-else :size="Math.round(size * 0.45)" aria-hidden="true" />
  </span>
</template>

<style scoped>
.category-thumb {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  overflow: hidden;
  border-radius: 14px;
  background: var(--color-surface-subtle);
  color: var(--color-text-secondary);
}
.category-thumb img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.category-thumb img.photo-cover {
  object-fit: cover;
}
</style>
