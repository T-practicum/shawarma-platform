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
    width="152"
    height="132"
    :loading="eager ? 'eager' : 'lazy'"
    alt=""
    @error="failedCategory = true"
  />
  <slot v-else />
</template>
