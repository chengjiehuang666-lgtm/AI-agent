import { createRouter, createWebHistory } from 'vue-router'
import ChatView from '@/views/ChatView.vue'
import KnowledgeView from '@/views/KnowledgeView.vue'
import SettingsView from '@/views/SettingsView.vue'

/**
 * 三个页面对应侧边栏底部三个入口。
 * meta.title 是顶栏显示的标题；meta.icon 是侧边栏入口前的符号（与原型一致）。
 */
const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/chat' },
    { path: '/chat', name: 'chat', component: ChatView, meta: { title: '对话', icon: '✦' } },
    { path: '/kb', name: 'kb', component: KnowledgeView, meta: { title: '知识库', icon: '▤' } },
    { path: '/settings', name: 'settings', component: SettingsView, meta: { title: '设置', icon: '⚙' } },
  ],
})

export default router
