<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useChatStore } from '@/stores/chat'

/**
 * 左侧窄栏：Knova logo 图标（蓝紫新星，public/knova-logo.png）、新对话、历史对话（可搜索、可折叠）。
 * 底部只有两个按钮：上「▤ 知识库」、下「⚙ 设置」。
 * 免登录单用户（chengjie 2026-12-22 明确要求：不要登录功能跟按钮，什么都不要登录）。
 * 历史对话是真接口列表，点开拉真消息。
 */
const chat = useChatStore()
const router = useRouter()
const route = useRoute()

const collapsed = ref(false) // 整个侧边栏收起成图标条
const historyFolded = ref(false) // 只折叠历史对话列表

/* 自定义细灰滚动条（原型同款）：原生滚动条在预览里看不见，所以手绘可拖拽 thumb，
   滚轮降速到 0.35 倍平滑滚动，列表底部渐变虚化进底部按钮区 */
const histWrapRef = ref<HTMLElement | null>(null)
const histBarRef = ref<HTMLElement | null>(null)
const histThumbRef = ref<HTMLElement | null>(null)
const thumbTop = ref(0)
const thumbHeight = ref(70)
const dragging = ref(false)

function syncThumb() {
  const wrap = histWrapRef.value
  const bar = histBarRef.value
  if (!wrap || !bar) return
  const max = wrap.scrollHeight - wrap.clientHeight
  if (max <= 0) {
    thumbHeight.value = 70
    thumbTop.value = 0
    return
  }
  const h = Math.min(90, Math.max(36, (bar.clientHeight * wrap.clientHeight) / wrap.scrollHeight * 0.55))
  thumbHeight.value = h
  thumbTop.value = ((bar.clientHeight - h) * wrap.scrollTop) / max
}

function onHistWheel(e: WheelEvent) {
  e.preventDefault()
  histWrapRef.value?.scrollBy({ top: e.deltaY * 0.35, behavior: 'smooth' })
}

let dragStartY = 0
let dragStartTop = 0
function onThumbDown(e: PointerEvent) {
  const wrap = histWrapRef.value
  if (!wrap) return
  dragStartY = e.clientY
  dragStartTop = wrap.scrollTop
  dragging.value = true
  ;(e.target as HTMLElement).setPointerCapture(e.pointerId)
}
function onThumbMove(e: PointerEvent) {
  const wrap = histWrapRef.value
  const bar = histBarRef.value
  if (!dragging.value || !wrap || !bar) return
  const max = wrap.scrollHeight - wrap.clientHeight
  wrap.scrollTop = dragStartTop + ((e.clientY - dragStartY) * max) / Math.max(1, bar.clientHeight - thumbHeight.value)
}
function onBarDown(e: PointerEvent) {
  const wrap = histWrapRef.value
  const bar = histBarRef.value
  if (!wrap || !bar || e.target === histThumbRef.value) return
  const r = bar.getBoundingClientRect()
  wrap.scrollTop = ((wrap.scrollHeight - wrap.clientHeight) * (e.clientY - r.top)) / r.height
}

onMounted(() => {
  histWrapRef.value?.addEventListener('wheel', onHistWheel, { passive: false })
  window.addEventListener('resize', syncThumb)
  setTimeout(syncThumb, 50)
})
onBeforeUnmount(() => {
  histWrapRef.value?.removeEventListener('wheel', onHistWheel)
  window.removeEventListener('resize', syncThumb)
})
watch(
  () => [chat.filteredConversations.length, historyFolded.value, collapsed.value],
  async () => {
    await nextTick()
    syncThumb()
  },
)

function onKnowledge() {
  router.push({ name: 'kb' })
}

function onNewChat() {
  chat.newChat()
  router.push({ name: 'chat' })
}

function onOpenConversation(id: number) {
  router.push({ name: 'chat' })
  chat.openConversation(id)
}

/** 会话时间：今天显示时分，昨天显示「昨天」，更早显示日期 */
function formatTime(iso?: string | null): string {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  const now = new Date()
  const day = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime()
  const diffDays = Math.round((day(now) - day(d)) / 86400000)
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  if (diffDays === 0) return `${hh}:${mm}`
  if (diffDays === 1) return '昨天'
  const md = `${d.getMonth() + 1}月${d.getDate()}日`
  return d.getFullYear() === now.getFullYear() ? md : `${d.getFullYear()}年${md}`
}
</script>

<template>
  <aside class="side" :class="{ collapsed }">
    <button
      class="collapse-btn"
      title="收起 / 展开侧边栏"
      @click="collapsed = !collapsed"
    >
      «
    </button>

    <div class="logo"><img src="/knova-logo.png" alt="Knova" /></div>

    <button class="new-btn" @click="onNewChat">
      <span class="icon">＋</span><span class="label"> 新对话</span>
    </button>

    <div class="hist-search">
      <span>⌕</span>
      <input v-model="chat.historyKeyword" placeholder="搜索历史对话" />
      <button
        v-if="chat.historyKeyword"
        class="hist-clear"
        title="清空搜索"
        @click="chat.historyKeyword = ''"
      >
        ✕
      </button>
    </div>

    <div
      class="hist-head"
      :class="{ folded: historyFolded }"
      @click="historyFolded = !historyFolded"
    >
      <span class="side-label">历史对话</span>
      <span class="fold">⌄</span>
    </div>

    <div class="hist-outer" :class="{ folded: historyFolded }">
    <div ref="histWrapRef" class="hist-wrap" @scroll="syncThumb">
      <div class="hist">
        <button
          v-for="item in chat.filteredConversations"
          :key="item.id"
          :class="{ active: item.id === chat.activeConversationId }"
          @click="onOpenConversation(item.id)"
        >
          <span class="hist-title">{{ item.title }}</span>
          <span class="hist-time">{{ formatTime(item.updatedAt || item.createdAt) }}</span>
        </button>
      </div>
      <div v-if="chat.filteredConversations.length === 0" class="hist-empty">
        {{ chat.historyKeyword ? `没有找到「${chat.historyKeyword}」相关对话` : '暂无历史对话' }}
      </div>
    </div>
    <div ref="histBarRef" class="hist-bar" @pointerdown="onBarDown">
      <div
        ref="histThumbRef"
        class="hist-thumb"
        :class="{ dragging }"
        :style="{ height: thumbHeight + 'px', top: thumbTop + 'px' }"
        @pointerdown="onThumbDown"
        @pointermove="onThumbMove"
        @pointerup="dragging = false"
      ></div>
    </div>
    </div>

    <div class="user">
      <button
        class="settings-btn"
        :class="{ active: route.name === 'kb' }"
        title="知识库"
        @click="onKnowledge"
      >
        <span class="icon">▤</span><span class="label">知识库</span>
      </button>
      <button
        class="settings-btn"
        :class="{ active: route.name === 'settings' }"
        title="设置"
        @click="router.push({ name: 'settings' })"
      >
        <span class="icon">⚙</span><span class="label">设置</span>
      </button>
    </div>
  </aside>
</template>

<style scoped>
.side {
  width: 232px;
  flex: none;
  border-right: 1px solid rgba(255, 255, 255, 0.65);
  display: flex;
  flex-direction: column;
  padding: 18px 14px;
  background: rgba(232, 241, 250, 0.55);
  backdrop-filter: blur(18px) saturate(160%);
  -webkit-backdrop-filter: blur(18px) saturate(160%);
  box-shadow: inset -1px 0 0 rgba(255, 255, 255, 0.5);
  transition:
    width 0.28s ease,
    padding 0.28s ease;
  overflow: hidden;
}
.side.collapsed {
  width: 58px;
  padding: 18px 9px;
}
/* 收起时只留图标：隐藏文字类元素，按钮居中（logo 图标保留显示） */
.side.collapsed .hist-search,
.side.collapsed .hist-head,
.side.collapsed .hist-outer,
.side.collapsed .label {
  display: none;
}
.side.collapsed .new-btn,
.side.collapsed .side-nav button {
  text-align: center;
  justify-content: center;
  padding: 10px 0;
}
.collapse-btn {
  align-self: flex-end;
  color: var(--muted);
  font-size: 14px;
  padding: 4px 8px;
  border-radius: 8px;
  margin-bottom: 6px;
  transition: all 0.2s;
}
.collapse-btn:hover {
  background: var(--hover);
  color: var(--ink);
}
.side.collapsed .collapse-btn {
  align-self: center;
  transform: rotate(180deg);
}
.logo {
  padding: 2px 8px 18px;
  line-height: 0;
}
.logo img {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  display: block;
}
.side.collapsed .logo {
  padding: 2px 0 18px;
  display: flex;
  justify-content: center;
}
.side.collapsed .logo img {
  width: 36px;
  height: 36px;
}
.new-btn {
  width: 100%;
  padding: 10px;
  border-radius: 11px;
  background: rgba(255, 255, 255, 0.45);
  backdrop-filter: blur(16px) saturate(170%);
  -webkit-backdrop-filter: blur(16px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.7);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.9),
    inset 0 -1px 0 rgba(255, 255, 255, 0.35),
    0 8px 28px rgba(43, 108, 176, 0.12);
  font-size: 13.5px;
  transition: all .15s;
  margin-bottom: 18px;
}
.new-btn:hover {
  border-color: var(--accent);
  color: var(--accent);
}
.side-label {
  font-size: 11.5px;
  color: var(--muted);
}
.hist-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 4px 0 10px;
  margin-bottom: 7px;
  cursor: pointer;
  border-radius: 8px;
}
.hist-head:hover {
  background: var(--hover);
}
.hist-head .side-label {
  padding: 6px 0;
}
.hist-head .fold {
  color: var(--muted);
  font-size: 13px;
  transition: transform 0.25s ease;
  padding: 6px 8px;
}
.hist-head.folded .fold {
  transform: rotate(-90deg);
}
/* 历史区占满剩余高度；折叠时高度归零，底部仍钉在最下面 */
.hist-outer {
  flex: 1;
  display: flex;
  min-height: 0;
  position: relative;
  transition: opacity 0.25s ease;
}
.hist-outer.folded {
  flex: 0 0 0;
  opacity: 0;
  overflow: hidden;
}
/* 滑到底部时列表渐变虚化进底部按钮区 */
.hist-outer::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 56px;
  pointer-events: none;
  background: linear-gradient(to bottom, rgba(232, 241, 250, 0), var(--side-bg) 85%);
}
.hist-wrap {
  flex: 1;
  overflow-y: auto;
  overflow-x: hidden;
  scrollbar-width: none;
  min-height: 0;
}
.hist-wrap::-webkit-scrollbar {
  display: none;
}
.hist-bar {
  width: 6px;
  flex: none;
  position: relative;
  margin-left: 2px;
}
.hist-thumb {
  position: absolute;
  left: 0;
  width: 6px;
  border-radius: 3px;
  background: #9aa3ad;
  cursor: grab;
  min-height: 40px;
}
.hist-thumb:hover,
.hist-thumb.dragging {
  background: #6b7280;
  cursor: grabbing;
}
.hist-search {
  display: flex;
  align-items: center;
  gap: 7px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.45);
  backdrop-filter: blur(16px) saturate(170%);
  -webkit-backdrop-filter: blur(16px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.7);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.9),
    inset 0 -1px 0 rgba(255, 255, 255, 0.35),
    0 8px 28px rgba(43, 108, 176, 0.12);
  padding: 8px 11px;
  margin-bottom: 16px;
  transition: border-color 0.15s;
}
.hist-search:focus-within {
  border-color: var(--accent);
}
.hist-search span {
  color: var(--muted);
  font-size: 13px;
}
.hist-search input {
  border: none;
  outline: none;
  background: none;
  font-family: inherit;
  font-size: 13px;
  width: 100%;
  color: var(--ink);
}
.hist-empty {
  color: var(--muted);
  font-size: 12.5px;
  text-align: center;
  padding: 16px 0;
}
.hist-clear {
  flex: none;
  color: var(--muted);
  font-size: 11px;
  padding: 2px 4px;
  border-radius: 6px;
  line-height: 1;
}
.hist-clear:hover {
  color: var(--ink);
  background: var(--hover);
}
.hist button {
  display: flex;
  align-items: baseline;
  gap: 8px;
  width: 100%;
  text-align: left;
  padding: 9px 10px;
  border-radius: 9px;
  font-size: 13.5px;
  transition: background .15s;
}
.hist-title {
  flex: 1;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.hist-time {
  flex: none;
  font-size: 11px;
  color: var(--muted);
  font-weight: 400;
}
.hist button:hover {
  background: var(--hover);
}
.hist button.active {
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 600;
}
.side-nav {
  margin-top: auto;
  border-top: 1px solid var(--line);
  padding-top: 12px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.side-nav button {
  display: flex;
  gap: 9px;
  align-items: center;
  padding: 9px 10px;
  border-radius: 9px;
  font-size: 13.5px;
  text-align: left;
}
.side-nav button:hover {
  background: var(--hover);
}
.side-nav button.active {
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 600;
}
.user {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 6px;
  padding: 12px 10px 2px;
  font-size: 13px;
  /* 钉在侧边栏底部：图标条状态下历史区隐藏、flex 撑高消失时也不跑到顶部 */
  flex: none;
  margin-top: auto;
}
.settings-btn {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  padding: 9px 10px;
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.45);
  backdrop-filter: blur(16px) saturate(170%);
  -webkit-backdrop-filter: blur(16px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.7);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.9),
    inset 0 -1px 0 rgba(255, 255, 255, 0.35),
    0 8px 28px rgba(43, 108, 176, 0.12);
  font-size: 13.5px;
  text-align: left;
  white-space: nowrap;
  transition: all .15s;
}
.settings-btn:hover {
  border-color: var(--accent);
  color: var(--accent);
}
.settings-btn.active {
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 600;
}
.side.collapsed .settings-btn {
  justify-content: center;
  padding: 9px 0;
}
</style>
