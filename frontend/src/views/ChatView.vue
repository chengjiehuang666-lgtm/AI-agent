<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { listKnowledgeBases } from '@/api'
import type { KnowledgeBase } from '@/api/types'
import { useChatStore } from '@/stores/chat'
import { useSettingsStore } from '@/stores/settings'
import { toast } from '@/utils/toast'

/**
 * 对话页：欢迎区（K 水印 + 时段问候 + 推荐问题）/ 消息流 / 输入区。
 * 消息和流式输出的状态都在 chat store 里，这个页面只负责展示和收集输入。
 * 「选择知识库」是真接口列表；问答走真 SSE 流式接口（免登录单用户），
 * 无对话模型 Key 时后端明确报错，不假装回答。
 */
const chat = useChatStore()
const settings = useSettingsStore()
const input = ref('')
const scrollRef = ref<HTMLElement | null>(null)
const knowledgeBases = ref<KnowledgeBase[]>([])

const openPop = ref<'attach' | 'kb' | null>(null)
function togglePop(name: 'attach' | 'kb') {
  openPop.value = openPop.value === name ? null : name
  if (name === 'kb' && openPop.value === 'kb') loadKnowledgeBases()
}
function closePops() {
  openPop.value = null
}

/** 真接口拉知识库列表 */
async function loadKnowledgeBases() {
  try {
    knowledgeBases.value = await listKnowledgeBases()
    chat.syncSelectedKbs(knowledgeBases.value)
  } catch {
    knowledgeBases.value = []
  }
}

onMounted(() => {
  loadKnowledgeBases()
  document.addEventListener('click', closePops)
})
onBeforeUnmount(() => document.removeEventListener('click', closePops))
/** 按当前时间生成问候语，与原型一致 */
const greeting = computed(() => {
  const h = new Date().getHours()
  const word = h < 6 ? '夜深了' : h < 12 ? '上午好' : h < 14 ? '中午好' : h < 18 ? '下午好' : '晚上好'
  return `${word}，今天想问点什么？`
})

const showWelcome = computed(() => chat.messages.length === 0)

/** 消息变化（包括流式逐字追加）时滚到底部 */
watch(
  () => chat.messages.map((m) => m.text).join('|'),
  async () => {
    await nextTick()
    if (scrollRef.value) scrollRef.value.scrollTop = scrollRef.value.scrollHeight
  },
)

function send() {
  const question = input.value.trim()
  if (!question || chat.answering) return
  input.value = ''
  chat.ask(question)
}

function onKeydown(e: KeyboardEvent) {
  // Enter 发送，Shift+Enter 换行
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    send()
  }
}

async function toggleWebSearch() {
  if (chat.webSearch) {
    chat.webSearch = false
    return
  }
  const mode = await settings.loadSearchStatus()
  chat.webSearch = true
  toast(mode === 'tavily'
    ? '联网搜索已开启（Tavily 通道）：知识库答不上时自动联网查'
    : '联网搜索已开启（免费免 Key 通道）：知识库答不上时自动联网查')
}
</script>

<template>
  <section class="view">
    <div ref="scrollRef" class="scroll">
      <div class="thread">
        <!-- 欢迎区：没有消息时显示 -->
        <div v-if="showWelcome" class="welcome">
          <div class="watermark" aria-hidden="true">KNOVA</div>
          <h2>{{ greeting }}</h2>
          <p>回答来自企业知识库，并附上依据来源</p>
        </div>

        <!-- 消息流 -->
        <template v-for="msg in chat.messages" :key="msg.id">
          <div v-if="msg.role === 'user'" class="msg me">
            <div class="bubble">{{ msg.text }}</div>
          </div>
          <div v-else class="msg ai">
            <div class="who"><img class="who-logo" src="/knova-logo.png" alt="" />Knova</div>
            <!-- 等待首字时显示骨架屏微光（原型 .skeleton） -->
            <div v-if="msg.typing" class="skeleton"><i></i><i></i><i></i></div>
            <div v-else class="body" :class="{ error: msg.error }">{{ msg.text }}</div>
            <div v-if="msg.basis" class="basis">
              依据：<button @click="msg.basisOpen = !msg.basisOpen">查看来源 ▾</button>
              <div v-if="msg.basisOpen" class="basis-detail">{{ msg.basis }}</div>
            </div>
          </div>
        </template>
      </div>
    </div>

    <!-- 输入区 -->
    <div class="composer-wrap">
      <div class="above-bar">
        <span class="pill-wrap" @click.stop>
          <button class="pill" @click="togglePop('attach')">📎 附件</button>
          <div v-if="openPop === 'attach'" class="glass-pop">
            <div class="dropzone" @click="toast('附件请到知识库页上传文档')">
              把文件拖到这里<br /><span>或点击选择 · PDF / Word / 图片</span>
            </div>
          </div>
        </span>
        <span class="pill-wrap" @click.stop>
          <button class="pill" @click="togglePop('kb')">▤ 选择知识库 <span class="chev">▾</span></button>
          <div v-if="openPop === 'kb'" class="glass-pop">
            <div v-if="knowledgeBases.length === 0" class="kb-empty">还没有知识库</div>
            <label v-for="kb in knowledgeBases" :key="kb.id" class="kb-item">
              <input
                type="checkbox"
                :checked="chat.selectedKbNames.includes(kb.name)"
                @change="chat.toggleKb(kb.name)"
              />
              {{ kb.name }}
            </label>
          </div>
        </span>
        <button class="pill" :class="{ on: chat.webSearch }" @click="toggleWebSearch">
          ◎ 联网搜索 <span class="switch"><i></i></span>
        </button>
      </div>

      <div class="composer">
        <textarea
          v-model="input"
          rows="2"
          placeholder="输入问题…"
          @keydown="onKeydown"
        />
        <div class="composer-bar">
          <button class="send" title="发送" @click="send">➤</button>
        </div>
      </div>
      <div class="hint">回答基于知识库检索生成 · AI 回答可能有误，重要信息请核对依据来源</div>
    </div>
  </section>
</template>

<style scoped>
.view {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  animation: fade 0.3s ease both;
}
.scroll {
  flex: 1;
  overflow: auto;
}
.thread {
  max-width: 760px;
  margin: 0 auto;
  padding: 34px 24px 20px;
}

/* 欢迎区 */
.welcome {
  text-align: center;
  padding: 118px 0 30px;
  position: relative;
}
.watermark {
  position: absolute;
  left: 50%;
  top: 2%;
  transform: translate(-50%, -50%);
  z-index: 0;
  pointer-events: none;
  font-size: 104px;
  letter-spacing: 0.01em;
  white-space: nowrap;
  font-weight: 800;
  font-style: italic;
  line-height: 1;
  color: transparent;
  background-image: radial-gradient(rgba(59, 130, 196, 0.75) 2.2px, transparent 2.3px);
  background-size: 9px 9px;
  -webkit-background-clip: text;
  background-clip: text;
}
.welcome > *:not(.watermark) {
  position: relative;
  z-index: 1;
}
.welcome h2 {
  font-size: 19px;
  font-weight: 600;
  margin-bottom: 8px;
}
.welcome p {
  color: var(--muted);
  font-size: 14px;
}
.suggest {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  max-width: 620px;
  margin: 30px auto 0;
}
.suggest button {
  text-align: left;
  background: rgba(255, 255, 255, 0.62);
  backdrop-filter: blur(3px);
  -webkit-backdrop-filter: blur(3px);
  border: 1px solid var(--line);
  border-radius: 14px;
  padding: 15px 17px;
  font-size: 13.5px;
  line-height: 1.6;
  transition: all 0.15s;
}
.suggest button:hover {
  border-color: var(--accent);
  transform: translateY(-2px);
}
.suggest b {
  display: block;
  font-size: 14px;
  margin-bottom: 2px;
}
.suggest span {
  color: var(--muted);
  font-size: 12.5px;
}

/* 消息 */
.msg {
  margin-bottom: 26px;
  animation: fade .3s ease both;
}
.msg.me {
  display: flex;
  justify-content: flex-end;
}
.msg.me .bubble {
  background: var(--bubble);
  border-radius: 16px 16px 4px 16px;
  padding: 11px 16px;
  max-width: 75%;
  line-height: 1.7;
}
.msg.ai .who {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 8px;
}
.msg.ai .who .who-logo {
  width: 24px;
  height: 24px;
  border-radius: 7px;
  display: block;
}
.msg.ai .body {
  line-height: 1.85;
  padding-left: 32px;
  white-space: pre-wrap;
}
.skeleton {
  max-width: 520px;
  margin-left: 32px;
}
.skeleton i {
  display: block;
  height: 13px;
  border-radius: 7px;
  margin: 9px 0;
  background: linear-gradient(90deg, rgba(185, 210, 234, 0.45), rgba(255, 255, 255, 0.85), rgba(185, 210, 234, 0.45));
  background-size: 200% 100%;
  animation: sk 1.2s infinite;
}
.skeleton i:nth-child(2) { width: 82%; }
.skeleton i:nth-child(3) { width: 58%; }
@keyframes sk {
  to { background-position: -200% 0; }
}
.basis {
  margin: 12px 0 0 32px;
  font-size: 12.5px;
  color: var(--muted);
}
.basis button {
  color: var(--accent);
  font-size: 12.5px;
}
.basis-detail {
  margin-top: 9px;
  border-left: 2.5px solid var(--accent-soft);
  padding: 4px 0 4px 13px;
  line-height: 1.75;
  white-space: pre-wrap;
}
.msg.ai .body.error {
  color: #b3541e;
}

/* 输入区 */
.composer-wrap {
  flex: none;
  padding: 8px 24px 22px;
}
.above-bar {
  max-width: 760px;
  margin: 0 auto 10px;
  display: flex;
  gap: 10px;
}
.pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  color: var(--ink);
  background: rgba(255, 255, 255, 0.45);
  backdrop-filter: blur(16px) saturate(170%);
  -webkit-backdrop-filter: blur(16px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.7);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.9),
    inset 0 -1px 0 rgba(255, 255, 255, 0.35),
    0 8px 28px rgba(43, 108, 176, 0.12);
  padding: 8px 15px;
  border-radius: 10px;
  transition: all .15s;
}
.pill:hover {
  border-color: #cfcfc8;
  box-shadow: 0 2px 8px rgba(31,31,30,.06);
}
.pill .chev {
  color: var(--muted);
  font-size: 11px;
}
.pill.on {
  background: rgba(225, 238, 251, 0.75);
  color: var(--accent);
  font-weight: 600;
}
.pill-wrap {
  position: relative;
  display: inline-flex;
}
.glass-pop {
  position: absolute;
  left: 0;
  bottom: calc(100% + 8px);
  min-width: 210px;
  padding: 10px;
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.55);
  backdrop-filter: blur(18px) saturate(170%);
  -webkit-backdrop-filter: blur(18px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.75);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.9),
    0 14px 40px rgba(43, 108, 176, 0.16);
  z-index: 30;
}
.dropzone {
  border: 1.5px dashed rgba(59, 130, 196, 0.5);
  border-radius: 11px;
  padding: 18px 14px;
  text-align: center;
  font-size: 13px;
  cursor: pointer;
}
.dropzone span {
  color: var(--muted);
  font-size: 11.5px;
}
.dropzone:hover {
  background: rgba(225, 238, 251, 0.6);
}
.kb-item {
  display: flex;
  gap: 8px;
  align-items: center;
  padding: 8px 9px;
  border-radius: 9px;
  font-size: 13px;
  cursor: pointer;
}
.kb-empty {
  padding: 9px;
  font-size: 13px;
  color: var(--muted);
  white-space: nowrap;
}
.kb-login {
  color: var(--accent);
  font-size: 13px;
  margin-left: 6px;
}
.kb-item:hover {
  background: rgba(219, 233, 246, 0.7);
}
.kb-item input {
  accent-color: var(--accent);
  width: 15px;
  height: 15px;
}
.switch {
  width: 32px;
  height: 18px;
  border-radius: 9px;
  background: rgba(125, 143, 163, 0.35);
  position: relative;
  transition: background 0.2s;
  flex: none;
}
.switch i {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: #fff;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.2);
  transition: left 0.2s;
}
.pill.on .switch {
  background: var(--accent);
}
.pill.on .switch i {
  left: 16px;
}
.composer {
  max-width: 760px;
  margin: 0 auto;
  background: rgba(255, 255, 255, 0.45);
  backdrop-filter: blur(16px) saturate(170%);
  -webkit-backdrop-filter: blur(16px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.7);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.9),
    inset 0 -1px 0 rgba(255, 255, 255, 0.35),
    0 8px 28px rgba(43, 108, 176, 0.12);
  border-radius: 18px;
  padding: 13px 16px;
  transition:
    box-shadow 0.25s,
    border-color 0.25s;
}
.composer:focus-within {
  border-color: rgba(59, 130, 196, 0.55);
  box-shadow:
    0 0 0 4px rgba(59, 130, 196, 0.12),
    0 14px 36px rgba(43, 108, 176, 0.16);
}
.composer textarea {
  width: 100%;
  border: none;
  outline: none;
  resize: none;
  font-family: inherit;
  font-size: 14.5px;
  line-height: 1.6;
  background: none;
  color: var(--ink);
}
.composer-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}
.send {
  margin-left: auto;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: var(--accent);
  color: #fff;
  font-size: 15px;
  transition: transform 0.15s;
}
.send:hover {
  transform: scale(1.07);
}
.hint {
  text-align: center;
  color: var(--muted);
  font-size: 11.5px;
  margin-top: 11px;
}
/* 窄屏：欢迎区与输入区收紧，KNOVA 字标缩小不溢出 */
@media (max-width: 900px) {
  .thread {
    padding: 20px 14px 16px;
  }
  .welcome {
    padding: 84px 0 24px;
  }
  .watermark {
    font-size: 62px;
  }
  .composer-wrap {
    padding: 10px 12px 14px;
  }
}
</style>
