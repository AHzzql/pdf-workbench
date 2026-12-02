<script setup lang="ts">
import { computed } from "vue";
import { groups, tools } from "../config/workbenchTools";
import AppIcon from "./AppIcon.vue";
const props = defineProps<{ query: string; tool: string }>();
defineEmits<{ choose: []; reset: [] }>();
const sections = computed(() => {
  const terms = props.query
    .trim()
    .toLowerCase()
    .replace(/jpg/g, "jpeg")
    .split(/\s+/);
  return groups
    .map((group) => ({
      ...group,
      items: tools.filter((item) => {
        const searchable = [item.title, item.hint, item.id, group.title]
          .join(" ")
          .toLowerCase();
        return (
          item.group === group.id &&
          terms.every((term) => searchable.includes(term))
        );
      }),
    }))
    .filter((group) => group.items.length);
});
</script>
<template>
  <nav class="tool-catalog" aria-label="文档工具">
    <section v-for="group in sections" :key="group.id">
      <h3>{{ group.title }}</h3>
      <RouterLink
        v-for="item in group.items"
        :key="item.id"
        :to="'/' + item.id"
        :class="{ selected: item.id === tool }"
        :title="item.hint"
        @click="$emit('choose')"
      >
        <AppIcon :name="item.id" /><span>{{ item.title }}</span>
        <span class="catalog-chevron" aria-hidden="true">›</span>
      </RouterLink>
    </section>
    <div v-if="!sections.length" class="catalog-empty" role="status">
      <AppIcon name="search" />
      <p>没有找到匹配的工具</p>
      <button type="button" class="text-button" @click="$emit('reset')">
        清除搜索
      </button>
    </div>
  </nav>
</template>
