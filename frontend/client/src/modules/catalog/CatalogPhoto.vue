<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { MenuItem, Photo } from '@/shared/api'
import { resolvePhotoUrl } from '@/shared/lib/media'

const props = defineProps<{ photo: Photo | null; category?: MenuItem['category']; eager?: boolean }>()
const categoryArt = { SHAWARMA: 'shawarma', DRINKS: 'drinks', SNACKS: 'snacks' }
const url = computed(() => resolvePhotoUrl(props.photo))
const failedUrl = ref<string | null>(null)
const failedCategory = ref(false)
watch(url, () => { failedUrl.value = null })
watch(() => props.category, () => { failedCategory.value = false })

function onPhotoError(event: Event) {
  failedUrl.value = (event.currentTarget as HTMLImageElement).src
}
</script>

<template>
  <img
    v-if="photo && url && url !== failedUrl"
    :key="url"
    :src="url"
    :width="photo.width"
    :height="photo.height"
    :loading="eager ? 'eager' : 'lazy'"
    class="catalog-photo--published"
    decoding="async"
    alt=""
    @error="onPhotoError"
  />
  <img
    v-else-if="category"
    :src="`/images/menu/${failedCategory ? 'fallback' : categoryArt[category]}.svg`"
    class="catalog-photo--illustration"
    width="128"
    height="128"
    :loading="eager ? 'eager' : 'lazy'"
    alt=""
    @error="failedCategory = true"
  />
  <slot v-else />
</template>

<style scoped>
.catalog-photo--published {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  background: var(--color-surface-subtle);
}
.catalog-photo--illustration {
  width: var(--illustration-size, 104px);
  max-width: 90%;
  max-height: 90%;
  height: auto;
  object-fit: contain;
}
</style>
