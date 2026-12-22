<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import AppSidebar from '@/components/AppSidebar.vue'
import RagPanel from '@/components/RagPanel.vue'
import { useChatStore } from '@/stores/chat'

/**
 * 应用外壳：左侧边栏 + 中间主区域（淡蓝渐变、顶栏、当前页面）+ 右侧检索流程面板。
 * 顶栏标题随路由变化；知识库文案来自 chat store，与对话页的选择联动。
 */
const route = useRoute()
const chat = useChatStore()

const title = computed(() => (route.meta.title as string) ?? '对话')

onMounted(() => {
  chat.loadConversations()
})

</script>

<template>
  <div class="app">
    <AppSidebar />
    <div class="main">
      <div class="top">
        <b>{{ title }}</b>
        <span class="kb-select">{{ chat.kbLabel }} ▾</span>
      </div>
      <RouterView />
    </div>
    <RagPanel />
  </div>
</template>

<style scoped>
.app {
  display: flex;
  height: 100vh;
}
.main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  position: relative;
  overflow: hidden;
}
.top {
  position: relative;
  z-index: 1;
  height: 54px;
  flex: none;
  display: flex;
  align-items: center;
  padding: 0 26px;
  gap: 12px;
}
.top b {
  font-size: 15px;
  white-space: nowrap;
}
.top .kb-select {
  font-size: 12.5px;
  color: var(--muted);
  border: 1px solid rgba(255, 255, 255, 0.7);
  background: rgba(255, 255, 255, 0.45);
  backdrop-filter: blur(16px) saturate(170%);
  -webkit-backdrop-filter: blur(16px) saturate(170%);
  padding: 5px 11px;
  border-radius: 99px;
}
/* 页面内容层级 */
.main :deep(.view) {
  position: relative;
  z-index: 1;
}
</style>
