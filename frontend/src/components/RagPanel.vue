<script setup lang="ts">
import { ref, watch } from 'vue'
import { useChatStore } from '@/stores/chat'
import { useSettingsStore } from '@/stores/settings'

/**
 * 右侧「检索流程」面板：网格背景 + 四阶段节点图（原型同款）。
 * 节点由后端 SSE 真实阶段事件驱动：命中分片、真实分数、重排保留数、
 * 生成模型名都来自本次问答，不再是演示数据。
 */
const chat = useChatStore()
const settings = useSettingsStore()
const closed = ref(false)

// 新问题进来时自动展开面板（与原型 runRag 一致）
watch(
  () => chat.ragRunId,
  () => {
    closed.value = false
  },
)

function nodeClass(step: number, extra = '') {
  return {
    node: true,
    [extra]: !!extra,
    lit: chat.ragStep >= step,
    current: chat.ragStep === step,
  }
}
</script>

<template>
  <aside class="rag" :class="{ closed }">
    <div class="rag-head"><b>检索流程</b><button @click="closed = true">»</button></div>
    <div class="rag-body">
      <p v-if="!chat.ragQuestion" class="rag-empty">
        提问后，这里会一步步显示：问题怎么向量化、从知识库检索到哪些分片、怎么重排、怎么拼提示词、最后怎么生成带引用的回答。
      </p>
      <div v-else class="flow">
        <svg class="flow-lines" viewBox="0 0 268 560" preserveAspectRatio="none">
          <path d="M134 78 C134 108,60 108,60 138" class="fl c1" />
          <path d="M134 78 C134 108,208 108,208 138" class="fl c2" />
          <path d="M60 196 C60 226,134 226,134 256" class="fl c2" />
          <path d="M208 196 C208 226,134 226,134 256" class="fl c1" />
          <path d="M134 314 L134 344" class="fl c3" />
          <path d="M134 402 L134 432" class="fl c3" />
        </svg>
        <div class="stage">STAGE 1 · 提问</div>
        <div :class="nodeClass(0, 'main-node')">
          <b>&gt;_ 用户问题</b>
          <p>{{ chat.ragQuestion }}</p>
          <span>向量化 · {{ settings.embedModel }}</span>
        </div>
        <div class="stage">STAGE 2 · 检索分片</div>
        <div class="node-row">
          <template v-if="chat.ragHits.length">
            <div v-for="(hit, i) in chat.ragHits.slice(0, 2)" :key="i" :class="nodeClass(1)">
              <b>{{ hit.documentName }}{{ hit.chunkIndex != null ? ' · 分片 ' + hit.chunkIndex : '' }}</b>
              <p>{{ hit.content || hit.question || '' }}</p>
              <span class="score">{{ hit.score.toFixed(2) }}</span>
            </div>
          </template>
          <div v-else :class="nodeClass(1)"><b>{{ chat.ragStep >= 1 ? '无命中分片' : '等待检索' }}</b><p>{{ chat.ragStep >= 1 ? '知识库里没有相关资料' : '混合检索（向量 + 全文）' }}</p></div>
        </div>
        <div class="stage">STAGE 3 · 重排校验</div>
        <div :class="nodeClass(2, 'shield')"><b>🛡 Rerank 重排</b><p>{{ chat.ragCandidateCount ? `Top ${chat.ragCandidateCount} 候选 → 留下最相关 ${chat.ragKept} 个分片` : '候选分片按相关性重排' }}</p></div>
        <div class="stage">STAGE 4 · 拼接生成</div>
        <div :class="nodeClass(3)"><b>拼接提示词</b><p>系统指令 + {{ chat.ragChunkCount || chat.ragKept || 0 }} 个分片 + 问题</p></div>
        <div v-if="chat.ragToolCalls.length" :class="nodeClass(3)">
          <b>🔧 外部 MCP 工具调用</b>
          <p v-for="(tc, i) in chat.ragToolCalls" :key="i">{{ tc.server }} · {{ tc.tool }}</p>
        </div>
        <div :class="nodeClass(4, 'doc-node')"><b>📄 {{ chat.ragModel || settings.chatModel || '未配置' }} 生成</b><p v-if="chat.ragError" class="rag-error">{{ chat.ragError }}</p><p v-else>流式回答 + 引用溯源 ✓</p></div>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.rag {
  width: 330px;
  flex: none;
  border-left: 1px solid rgba(255, 255, 255, 0.65);
  background: rgba(255, 255, 255, 0.4);
  backdrop-filter: blur(18px) saturate(160%);
  -webkit-backdrop-filter: blur(18px) saturate(160%);
  display: flex;
  flex-direction: column;
  transition:
    width 0.28s ease,
    opacity 0.28s;
}
.rag.closed {
  width: 0;
  opacity: 0;
  overflow: hidden;
  border: none;
}
.rag-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 16px 16px 10px;
  font-size: 14px;
  white-space: nowrap;
}
.rag-head button {
  color: var(--muted);
  font-size: 15px;
}
.rag-error {
  color: #b3541e !important;
}
.rag-body {
  flex: 1;
  overflow-y: auto;
  padding: 4px 16px 20px;
  position: relative;
  background-image:
    linear-gradient(rgba(127, 179, 221, 0.14) 1px, transparent 1px),
    linear-gradient(90deg, rgba(127, 179, 221, 0.14) 1px, transparent 1px);
  background-size: 26px 26px;
}
.rag-body::before {
  content: '';
  position: absolute;
  inset: 0;
  background: radial-gradient(420px 200px at 50% 0%, rgba(56, 189, 248, 0.22), transparent 70%);
  pointer-events: none;
}
.rag-empty {
  color: var(--muted);
  font-size: 12.5px;
  line-height: 1.7;
  position: relative;
}
.flow {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 18px;
  padding-bottom: 10px;
}
.flow-lines {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
}
.fl {
  fill: none;
  stroke-width: 1.6;
  stroke-dasharray: 5 4;
  animation: dash 1.2s linear infinite;
  opacity: 0.45;
  filter: drop-shadow(0 0 5px currentColor);
}
.fl.c1 { stroke: #f59e0b; color: #f59e0b; }
.fl.c2 { stroke: #38bdf8; color: #38bdf8; }
.fl.c3 { stroke: #818cf8; color: #818cf8; }
@keyframes dash {
  to { stroke-dashoffset: -18; }
}
.stage {
  font-size: 10.5px;
  letter-spacing: 2px;
  text-align: center;
  position: relative;
  font-family: ui-monospace, Consolas, monospace;
  color: #2b6cb0;
  text-shadow: 0 0 8px rgba(56, 189, 248, 0.5);
  opacity: 0.75;
}
.stage::before {
  content: '◆ ';
  color: #38bdf8;
}
/* 科幻 HUD 切角节点；辉光克制，只有当前步最亮 */
.node {
  position: relative;
  background: rgba(255, 255, 255, 0.45);
  backdrop-filter: blur(12px);
  -webkit-backdrop-filter: blur(12px);
  border: 1.5px solid rgba(185, 210, 234, 0.9);
  border-radius: 4px;
  clip-path: polygon(12px 0, 100% 0, 100% calc(100% - 12px), calc(100% - 12px) 100%, 0 100%, 0 12px);
  padding: 11px 13px;
  opacity: 0.38;
  transition: all 0.35s;
}
.node b {
  font-size: 13px;
  display: block;
  font-family: ui-monospace, Consolas, monospace;
  letter-spacing: 0.5px;
}
.node p {
  color: var(--muted);
  font-size: 11.5px;
  margin-top: 3px;
  line-height: 1.55;
  word-break: break-all;
}
.node span {
  color: var(--accent);
  font-size: 11px;
}
.node .score {
  position: absolute;
  top: 10px;
  right: 11px;
  font-weight: 700;
  font-family: ui-monospace, Consolas, monospace;
  text-shadow: 0 0 8px rgba(20, 184, 166, 0.8);
}
.node::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  top: 0;
  height: 1px;
  background: linear-gradient(90deg, transparent, rgba(56, 189, 248, 0.9), transparent);
  opacity: 0;
}
.node.lit {
  opacity: 0.85;
  border-color: var(--accent);
  box-shadow:
    0 0 0 1px rgba(56, 189, 248, 0.35),
    0 6px 20px rgba(56, 189, 248, 0.18);
}
.node.lit::after {
  opacity: 0.55;
  animation: scan 2.6s ease-in-out infinite;
}
.node.current {
  opacity: 1;
  box-shadow:
    0 0 0 1.5px rgba(56, 189, 248, 0.7),
    0 0 28px rgba(56, 189, 248, 0.4),
    inset 0 0 20px rgba(56, 189, 248, 0.14);
  transform: translateY(-1px);
}
@keyframes scan {
  0% { top: 0; }
  50% { top: calc(100% - 1px); }
  100% { top: 0; }
}
.main-node {
  border-color: #f59e0b;
  background: rgba(255, 251, 235, 0.75);
}
.node-row {
  display: flex;
  gap: 12px;
}
.node-row .node {
  flex: 1;
}
</style>
