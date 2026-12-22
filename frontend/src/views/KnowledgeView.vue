<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ApiError, listDocumentChunks } from '@/api'
import type { DocumentChunk, KbDocument } from '@/api/types'
import { useKnowledgeStore } from '@/stores/knowledge'
import { toast } from '@/utils/toast'

/**
 * 知识库页（真接口，免登录单用户）：清爽表格风。
 * 顶部知识库切换 + 工具栏（上传文档 / 按名称搜索），下面文档表格：
 * 文件名称 / 文件状态 / 字符数 / 分段 / 启用状态 / 操作（查看分片、删除）。
 * 上传后后端异步解析→分片→向量化，状态靠 store 轮询刷新到 DONE / FAILED。
 */
const knowledge = useKnowledgeStore()

const fileInput = ref<HTMLInputElement | null>(null)
/** 当前选中的知识库（切换标签与上传目标同一个） */
const uploadKbId = ref<number | null>(null)
const showCreate = ref(false)
const newKbName = ref('')
const newKbDesc = ref('')
const busy = ref(false)
const keyword = ref('')

async function refresh() {
  try {
    await knowledge.load()
    if (uploadKbId.value === null && knowledge.knowledgeBases.length) {
      uploadKbId.value = knowledge.knowledgeBases[0].id
    }
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '加载失败，请稍后重试')
  }
}

onMounted(refresh)

function docCountOf(kbId: number) {
  return knowledge.documents.filter((d) => d.knowledgeBaseId === kbId).length
}

/** 表格只显示当前知识库的文档，再按名称关键词过滤 */
const visibleDocs = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return knowledge.documents.filter(
    (d) =>
      d.knowledgeBaseId === uploadKbId.value &&
      (!kw || d.fileName.toLowerCase().includes(kw)),
  )
})

const STATUS_TEXT: Record<KbDocument['status'], string> = {
  PENDING: '排队中',
  PARSING: '解析中',
  EMBEDDING: '向量化中',
  DONE: '成功',
  FAILED: '失败',
}

/** 字符数：4400 显示 4.4k，493 显示 493，没数据（处理中/失败）显示 — */
function charText(doc: KbDocument) {
  const n = doc.charCount
  if (!n) return '—'
  return n >= 1000 ? `${(n / 1000).toFixed(1).replace(/\.0$/, '')}k` : String(n)
}

/** 处理中文档的进度条：按状态映射（后端不回报百分比） */
const processingProgress = computed(() => {
  const doc = knowledge.documents.find((d) => d.status !== 'DONE' && d.status !== 'FAILED')
  if (!doc) return null
  return { PENDING: 15, PARSING: 45, EMBEDDING: 75 }[doc.status as 'PENDING' | 'PARSING' | 'EMBEDDING']
})

async function onCreateKb() {
  const name = newKbName.value.trim()
  if (!name) {
    toast('请填写知识库名称')
    return
  }
  busy.value = true
  try {
    const kb = await knowledge.createKb(name, newKbDesc.value.trim())
    uploadKbId.value = kb.id
    newKbName.value = ''
    newKbDesc.value = ''
    showCreate.value = false
    toast(`知识库「${kb.name}」已创建`)
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '创建失败，请稍后重试')
  } finally {
    busy.value = false
  }
}

async function onDeleteKb(id: number, name: string) {
  if (!window.confirm(`确定删除知识库「${name}」吗？里面的文档和分片会一起删除。`)) return
  try {
    await knowledge.removeKb(id)
    if (uploadKbId.value === id) uploadKbId.value = knowledge.knowledgeBases[0]?.id ?? null
    toast(`知识库「${name}」已删除`)
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '删除失败，请稍后重试')
  }
}

function pickFile() {
  if (!uploadKbId.value) {
    toast('请先新建一个知识库，再上传文档')
    return
  }
  fileInput.value?.click()
}

async function onFileChosen(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || !uploadKbId.value) return
  try {
    await knowledge.upload(uploadKbId.value, file)
    toast('已上传，正在解析入库…')
  } catch (err) {
    toast(err instanceof ApiError ? err.message : '上传失败，请稍后重试')
  }
}

async function onDeleteDoc(doc: KbDocument) {
  if (!window.confirm(`确定删除文档「${doc.fileName}」吗？`)) return
  try {
    await knowledge.removeDocument(doc.id)
    toast('文档已删除')
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '删除失败，请稍后重试')
  }
}

/** 分片预览弹窗：点开拉该文档全部分片（序号/字数/正文） */
const chunkDoc = ref<KbDocument | null>(null)
const chunks = ref<DocumentChunk[]>([])
const chunksLoading = ref(false)

async function onViewChunks(doc: KbDocument) {
  chunkDoc.value = doc
  chunks.value = []
  chunksLoading.value = true
  try {
    chunks.value = await listDocumentChunks(doc.id)
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '分片加载失败，请稍后重试')
    chunkDoc.value = null
  } finally {
    chunksLoading.value = false
  }
}
</script>

<template>
  <section class="view">
    <div class="page">
      <h2>文档</h2>
      <div class="sub">上传文档，AI 就会照着里面的内容回答</div>

      <!-- 知识库切换：标签页，带文档数；当前库可删除 -->
      <div class="kb-tabs">
        <button
          v-for="kb in knowledge.knowledgeBases"
          :key="kb.id"
          class="kb-tab"
          :class="{ active: kb.id === uploadKbId }"
          :title="kb.description || kb.name"
          @click="uploadKbId = kb.id"
        >
          📘 {{ kb.name }}
          <span class="kb-count">{{ docCountOf(kb.id) }}</span>
          <span
            v-if="kb.id === uploadKbId"
            class="kb-del"
            title="删除这个知识库"
            @click.stop="onDeleteKb(kb.id, kb.name)"
          >✕</span>
        </button>
        <button v-if="!showCreate" class="kb-tab add" @click="showCreate = true">＋ 新建知识库</button>
      </div>

      <!-- 新建知识库 -->
      <div v-if="showCreate" class="create-card">
        <input v-model="newKbName" placeholder="知识库名称，如：产品手册" maxlength="128" />
        <input v-model="newKbDesc" placeholder="描述（可选），如：说明书、规格参数" maxlength="512" />
        <div class="create-btns">
          <button class="ghost-btn" @click="showCreate = false">取消</button>
          <button class="primary-btn" :disabled="busy" @click="onCreateKb">创建</button>
        </div>
      </div>

      <!-- 工具栏 + 文档表格（玻璃卡） -->
      <div class="table-card">
        <div class="toolbar">
          <button class="primary-btn upload-btn" :disabled="knowledge.uploading" @click="pickFile">
            {{ knowledge.uploading ? '上传中…' : '上传文档' }}
          </button>
          <span class="toolbar-hint">PDF / Word / Markdown / TXT</span>
          <label class="search">
            <span class="search-ic">⌕</span>
            <input v-model="keyword" placeholder="按名称搜索" />
          </label>
          <input
            ref="fileInput"
            type="file"
            accept=".pdf,.doc,.docx,.md,.txt,.xlsx,.xls,.ppt,.pptx"
            hidden
            @change="onFileChosen"
          />
        </div>
        <div v-if="processingProgress !== null" class="progress">
          <i :style="{ width: processingProgress + '%' }"></i>
        </div>

        <table class="doc-table">
          <thead>
            <tr>
              <th class="col-name">文件名称</th>
              <th class="col-status">文件状态</th>
              <th class="col-num">字符数</th>
              <th class="col-num">分段</th>
              <th class="col-status">启用状态</th>
              <th class="col-ops">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="doc in visibleDocs" :key="doc.id">
              <td class="col-name" :title="doc.fileName">📄 {{ doc.fileName }}</td>
              <td class="col-status">
                <span
                  class="dot"
                  :class="{
                    ok: doc.status === 'DONE',
                    doing: doc.status !== 'DONE' && doc.status !== 'FAILED',
                    failed: doc.status === 'FAILED',
                  }"
                ></span>
                <span :title="doc.status === 'FAILED' ? doc.errorMessage || '' : ''">
                  {{ STATUS_TEXT[doc.status] }}
                </span>
              </td>
              <td class="col-num">{{ charText(doc) }}</td>
              <td class="col-num">{{ doc.chunkCount ?? 0 }}</td>
              <td class="col-status">
                <template v-if="doc.status === 'DONE'">
                  <span class="dot ok"></span>已启用
                </template>
                <span v-else class="muted">未启用</span>
              </td>
              <td class="col-ops">
                <button class="op-btn" title="查看这份文档切成了哪些分片" @click="onViewChunks(doc)">
                  查看分片
                </button>
                <button class="op-btn danger" title="删除文档" @click="onDeleteDoc(doc)">删除</button>
              </td>
            </tr>
          </tbody>
        </table>

        <p v-if="knowledge.knowledgeBases.length === 0 && !knowledge.loading" class="note">
          还没有知识库，点上面「＋ 新建知识库」建一个，再上传文档。
        </p>
        <p v-else-if="visibleDocs.length === 0 && !knowledge.loading" class="note">
          {{ keyword.trim() ? '没有匹配这个名称的文档。' : '这个知识库还没有文档，点「上传文档」添加。' }}
        </p>
      </div>
    </div>

    <!-- 分片预览弹窗 -->
    <Teleport to="body">
      <div v-if="chunkDoc" class="chunk-mask" @click.self="chunkDoc = null">
        <div class="chunk-card">
          <button class="chunk-close" @click="chunkDoc = null">✕</button>
          <h3>分片预览</h3>
          <p class="chunk-sub">
            📄 {{ chunkDoc.fileName }}<template v-if="!chunksLoading"> · 共 {{ chunks.length }} 个分片</template>
          </p>
          <p v-if="chunksLoading" class="chunk-empty">正在加载分片…</p>
          <p v-else-if="chunks.length === 0" class="chunk-empty">
            还没有分片（文档处理完成后这里会显示切分结果）。
          </p>
          <div v-else class="chunk-list">
            <div v-for="c in chunks" :key="c.id" class="chunk-item">
              <div class="chunk-head">
                <span class="chunk-idx">分片 {{ c.chunkIndex + 1 }}</span>
                <span class="chunk-meta">{{ c.charCount }} 字<template v-if="c.source"> · {{ c.source }}</template></span>
              </div>
              <p class="chunk-body">{{ c.content }}</p>
            </div>
          </div>
        </div>
      </div>
    </Teleport>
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
.page {
  max-width: 980px;
  margin: 0 auto;
  width: 100%;
  padding: 30px 24px;
  overflow: auto;
}
.page h2 {
  font-size: 21px;
  margin-bottom: 6px;
}
.page .sub {
  color: var(--muted);
  font-size: 13.5px;
  margin-bottom: 20px;
}

/* 知识库切换标签 */
.kb-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 14px;
}
.kb-tab {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 8px 14px;
  border-radius: 999px;
  font-size: 13.5px;
  color: var(--ink);
  background: rgba(255, 255, 255, 0.45);
  backdrop-filter: blur(14px) saturate(170%);
  -webkit-backdrop-filter: blur(14px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.7);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9);
  transition: all 0.15s;
}
.kb-tab:hover {
  border-color: var(--accent);
}
.kb-tab.active {
  background: var(--accent-soft);
  border-color: var(--accent);
  color: var(--avatar-ink);
  font-weight: 600;
}
.kb-tab.add {
  color: var(--muted);
  border-style: dashed;
  border-color: rgba(59, 130, 196, 0.5);
}
.kb-tab.add:hover {
  color: var(--accent);
}
.kb-count {
  font-size: 11.5px;
  color: var(--muted);
  background: rgba(255, 255, 255, 0.7);
  border-radius: 999px;
  padding: 1px 7px;
}
.kb-del {
  font-size: 11px;
  color: var(--muted);
  padding: 1px 3px;
  border-radius: 6px;
}
.kb-del:hover {
  color: #c0392b;
}

/* 表格玻璃卡 */
.table-card {
  background: rgba(255, 255, 255, 0.5);
  backdrop-filter: blur(16px) saturate(170%);
  -webkit-backdrop-filter: blur(16px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.7);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 8px 28px rgba(43, 108, 176, 0.12);
  border-radius: 16px;
  padding: 16px 18px 8px;
}
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}
.upload-btn {
  flex: none;
}
.toolbar-hint {
  color: var(--muted);
  font-size: 12.5px;
}
.search {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 6px;
  background: rgba(255, 255, 255, 0.8);
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 7px 12px;
  width: 230px;
}
.search:focus-within {
  border-color: rgba(59, 130, 196, 0.6);
  box-shadow: 0 0 0 3px rgba(59, 130, 196, 0.12);
}
.search-ic {
  color: var(--muted);
  font-size: 15px;
  line-height: 1;
}
.search input {
  border: none;
  outline: none;
  background: none;
  font-size: 13px;
  color: var(--ink);
  width: 100%;
  font-family: inherit;
}
.progress {
  height: 8px;
  border-radius: 4px;
  background: rgba(185, 210, 234, 0.4);
  overflow: hidden;
  margin-bottom: 10px;
}
.progress i {
  display: block;
  height: 100%;
  border-radius: 4px;
  background: linear-gradient(90deg, #7fb3dd, var(--accent));
  transition: width 0.3s;
}

/* 文档表格 */
.doc-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13.5px;
}
.doc-table th {
  text-align: left;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--muted);
  padding: 10px 10px;
  border-bottom: 1px solid var(--line);
  white-space: nowrap;
}
.doc-table td {
  padding: 13px 10px;
  border-bottom: 1px solid rgba(215, 229, 242, 0.65);
  vertical-align: middle;
}
.doc-table tbody tr:last-child td {
  border-bottom: none;
}
.doc-table tbody tr {
  transition: background 0.12s;
}
.doc-table tbody tr:hover {
  background: rgba(225, 238, 251, 0.55);
}
.col-name {
  max-width: 340px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.col-status {
  white-space: nowrap;
  width: 110px;
}
.col-num {
  white-space: nowrap;
  width: 76px;
  color: var(--ink);
}
.col-ops {
  white-space: nowrap;
  width: 150px;
  text-align: right;
}
.dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  margin-right: 7px;
  vertical-align: 1px;
}
.dot.ok {
  background: #2fbf71;
}
.dot.doing {
  background: #e8a13d;
  animation: pulse 1.2s ease-in-out infinite;
}
.dot.failed {
  background: #d64541;
}
@keyframes pulse {
  50% {
    opacity: 0.35;
  }
}
.muted {
  color: var(--muted);
}
.op-btn {
  font-size: 12.5px;
  color: var(--accent);
  padding: 5px 9px;
  border-radius: 8px;
  transition: all 0.15s;
}
.op-btn:hover {
  background: var(--accent-soft);
}
.op-btn.danger {
  color: var(--muted);
}
.op-btn.danger:hover {
  color: #c0392b;
  background: rgba(192, 57, 43, 0.08);
}
.note {
  color: var(--muted);
  font-size: 13px;
  text-align: center;
  padding: 30px 0 24px;
}

/* 新建知识库 */
.primary-btn {
  background: var(--accent);
  color: #fff;
  border-radius: 10px;
  padding: 8px 20px;
  font-size: 13px;
}
.primary-btn:disabled {
  opacity: 0.6;
  cursor: default;
}
.ghost-btn {
  font-size: 13px;
  padding: 8px 16px;
  border-radius: 10px;
  border: 1px solid var(--line);
  background: var(--input-bg);
}
.create-card {
  margin-bottom: 14px;
  padding: 16px;
  border-radius: 15px;
  background: rgba(255, 255, 255, 0.5);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  border: 1px solid rgba(255, 255, 255, 0.75);
  box-shadow: inset 0 1px 0 #fff;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.create-card input {
  width: 100%;
  padding: 9px 12px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.8);
  font-size: 13px;
  color: var(--ink);
  outline: none;
  box-sizing: border-box;
  font-family: inherit;
}
.create-card input:focus {
  border-color: rgba(59, 130, 196, 0.6);
  box-shadow: 0 0 0 3px rgba(59, 130, 196, 0.12);
}
.create-btns {
  display: flex;
  gap: 10px;
  justify-content: flex-end;
}

/* 分片预览弹窗 */
.chunk-mask {
  position: fixed;
  inset: 0;
  background: rgba(28, 43, 58, 0.38);
  z-index: 50;
  display: grid;
  place-items: center;
  padding: 16px;
}
.chunk-card {
  background: rgba(255, 255, 255, 0.55);
  backdrop-filter: blur(16px) saturate(170%);
  -webkit-backdrop-filter: blur(16px) saturate(170%);
  border: 1px solid rgba(255, 255, 255, 0.7);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.9), 0 18px 50px rgba(43, 108, 176, 0.18);
  border-radius: 16px;
  width: 680px;
  max-width: 100%;
  max-height: calc(100vh - 32px);
  display: flex;
  flex-direction: column;
  padding: 24px 26px 20px;
  box-sizing: border-box;
}
.chunk-card h3 {
  margin: 0 0 4px;
  font-size: 17px;
}
.chunk-sub {
  margin: 0 0 14px;
  color: var(--muted);
  font-size: 12.5px;
  word-break: break-all;
}
.chunk-close {
  float: right;
  color: var(--muted);
  font-size: 16px;
}
.chunk-empty {
  color: var(--muted);
  font-size: 13px;
  text-align: center;
  padding: 28px 0;
}
.chunk-list {
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-right: 4px;
}
.chunk-item {
  background: rgba(255, 255, 255, 0.55);
  border: 1px solid rgba(255, 255, 255, 0.75);
  border-radius: 12px;
  padding: 12px 14px;
}
.chunk-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 6px;
}
.chunk-idx {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--accent);
  flex: none;
}
.chunk-meta {
  font-size: 12px;
  color: var(--muted);
}
.chunk-body {
  margin: 0;
  font-size: 13px;
  line-height: 1.75;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
