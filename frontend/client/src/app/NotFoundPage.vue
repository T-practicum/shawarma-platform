<script setup lang="ts">
import StatePanel from '@/shared/ui/StatePanel.vue'
</script>
<template>
  <main id="main-content" class="page">
    <h1 class="sr-only">Страница не найдена</h1>
    <StatePanel title="Такой страницы нет" message="Возможно, ссылка устарела. Начните с выбора точки.">
      <RouterLink class="button button--primary" to="/">Выбрать точку</RouterLink>
    </StatePanel>
  </main>
</template>
