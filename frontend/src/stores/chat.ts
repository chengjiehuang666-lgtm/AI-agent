import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { listConversationMessages, listConversations, streamChat } from '@/api'
import type { ChatMessage, Citation, ConversationSummary, RagHit } from '@/api/types'

let nextMessageId = 1

/** 引用列表格式化成「依据」文案 */
export function formatCitations(citations?: Citation[] | null): string | undefined {
  if (!citations?.length) return undefined
  return citations
    .map((c, i) => {
      if (c.source === 'faq') return `[${i + 1}] FAQ：${c.question ?? ''}`
      if (c.source === 'web') return `[${c.index ?? i + 1}] 网页《${c.title ?? '网页来源'}》${c.url ? ' ' + c.url : ''}`
      const score = typeof c.score === 'number' ? ` · 相似度 ${c.score.toFixed(2)}` : ''
      const chunk = c.chunkIndex != null ? ` 分片 ${c.chunkIndex}` : ''
      return `[${c.index ?? i + 1}] 《${c.documentName ?? '知识库文档'}》${chunk}${score}`
    })
    .join('\n')
}

/** 后端阶段 → 面板节点步序（0 提问 / 1 检索 / 2 重排 / 3 拼接 / 4 生成） */
const STAGE_STEP: Record<string, number> = {
  question: 0,
  faq: 0,
  embedding: 0,
  retrieval: 1,
  rerank: 2,
  prompt: 3,
  websearch: 1,
  generation: 4,
  citation: 4,
  toolcall: 3,
}

/**
 * 对话状态：消息流、历史对话、联网搜索开关、当前选中的知识库、检索流程真实状态。
 * 侧边栏和对话页共用这份状态，所以放 Pinia store 而不是某个页面里。
 * 问答走真 SSE（POST /api/chat）：阶段事件点亮右侧面板，token 流式追加，
 * 无 Key 是明确错误消息，不冒充回答。
 */
export const useChatStore = defineStore('chat', () => {
  const messages = ref<ChatMessage[]>([])
  const conversations = ref<ConversationSummary[]>([])
  const activeConversationId = ref<number | null>(null)
  const historyKeyword = ref('')
  const webSearch = ref(false)
  const answering = ref(false)
  /** 当前对话使用的知识库（真接口加载后默认全选，见 syncSelectedKbs） */
  const selectedKbNames = ref<string[]>([])
  const kbIdByName = ref<Record<string, number>>({})
  /** 检索流程面板真实状态：问题、当前步、命中分片、候选数、保留数、生成模型、错误 */
  const ragQuestion = ref('')
  const ragStep = ref(-1)
  const ragRunId = ref(0)
  const ragHits = ref<RagHit[]>([])
  const ragCandidateCount = ref(0)
  const ragKept = ref(0)
  const ragChunkCount = ref(0)
  const ragModel = ref('')
  const ragError = ref('')
  const ragSource = ref('')
  const ragToolCalls = ref<{ server: string; tool: string }[]>([])

  function resetRag(question: string) {
    ragQuestion.value = question
    ragStep.value = 0
    ragRunId.value += 1
    ragHits.value = []
    ragCandidateCount.value = 0
    ragKept.value = 0
    ragChunkCount.value = 0
    ragModel.value = ''
    ragError.value = ''
    ragSource.value = ''
    ragToolCalls.value = []
  }

  /** 按搜索词过滤后的历史对话（标题匹配，不分大小写） */
  const filteredConversations = computed(() => {
    const kw = historyKeyword.value.trim().toLowerCase()
    if (!kw) return conversations.value
    return conversations.value.filter((c) => c.title.toLowerCase().includes(kw))
  })

  /** 顶栏显示的知识库文案，如「知识库：产品手册 + 售后政策」 */
  const kbLabel = computed(() =>
    selectedKbNames.value.length
      ? `知识库：${selectedKbNames.value.join(' + ')}`
      : '知识库：未选择',
  )

  /** 拉真历史（免登录单用户，直接拉） */
  async function loadConversations() {
    try {
      conversations.value = await listConversations()
    } catch {
      conversations.value = []
    }
  }

  /** 点开历史会话：拉真消息加载进消息流 */
  async function openConversation(id: number) {
    if (answering.value) return
    activeConversationId.value = id
    ragQuestion.value = ''
    ragStep.value = -1
    ragError.value = ''
    try {
      const list = await listConversationMessages(id)
      messages.value = list.map((m) => ({
        id: nextMessageId++,
        role: m.role === 'user' ? ('user' as const) : ('ai' as const),
        text: m.content,
        basis: formatCitations(m.citations),
      }))
    } catch {
      messages.value = [
        { id: nextMessageId++, role: 'ai', text: '历史消息加载失败，请稍后重试。', error: true },
      ]
    }
  }

  /** 新对话：清空消息流回到欢迎区；后端会话在首次提问时真新建 */
  function newChat() {
    if (answering.value) return
    messages.value = []
    activeConversationId.value = null
    ragQuestion.value = ''
    ragStep.value = -1
    ragError.value = ''
  }

  function toggleKb(name: string) {
    const i = selectedKbNames.value.indexOf(name)
    if (i >= 0) selectedKbNames.value.splice(i, 1)
    else selectedKbNames.value.push(name)
  }

  /** 知识库列表从真接口加载后调用：记录 id 映射，剔除已不存在的选中项，首次默认全选 */
  function syncSelectedKbs(kbs: { id: number; name: string }[]) {
    kbIdByName.value = Object.fromEntries(kbs.map((kb) => [kb.name, kb.id]))
    const names = kbs.map((kb) => kb.name)
    selectedKbNames.value = selectedKbNames.value.filter((n) => names.includes(n))
    if (selectedKbNames.value.length === 0) selectedKbNames.value = [...names]
  }

  /**
   * 发送一个问题：用户消息 + 骨架 AI 消息入流，
   * SSE 阶段事件驱动面板，token 逐段追加，done 补引用并刷新历史，
   * error 把后端明确报错显示为错误消息。
   */
  async function ask(question: string) {
    if (answering.value) return
    answering.value = true
    resetRag(question)
    messages.value.push({ id: nextMessageId++, role: 'user', text: question })
    messages.value.push({ id: nextMessageId++, role: 'ai', text: '', typing: true })
    const aiMessage = messages.value[messages.value.length - 1]
    const knowledgeBaseIds = selectedKbNames.value
      .map((n) => kbIdByName.value[n])
      .filter((id): id is number => typeof id === 'number')

    try {
      await streamChat(
        { question, conversationId: activeConversationId.value, knowledgeBaseIds, webSearch: webSearch.value },
        {
          onStage(stage, data) {
            const step = STAGE_STEP[stage]
            if (step != null) ragStep.value = Math.max(ragStep.value, step)
            if (stage === 'question' && typeof data.conversationId === 'number') {
              activeConversationId.value = data.conversationId
              // 新会话一发消息就进历史列表（带当前时间），不用等回答结束刷新
              const now = new Date().toISOString()
              const existing = conversations.value.find((c) => c.id === data.conversationId)
              if (existing) {
                existing.updatedAt = now
                conversations.value = [
                  existing,
                  ...conversations.value.filter((c) => c.id !== existing.id),
                ]
              } else {
                conversations.value = [
                  { id: data.conversationId, title: question, createdAt: now, updatedAt: now },
                  ...conversations.value,
                ]
              }
            }
            if (stage === 'rerank' && typeof data.kept === 'number') ragKept.value = data.kept
            if (stage === 'prompt' && typeof data.chunks === 'number') {
              ragChunkCount.value = data.chunks
            }
            if (stage === 'generation' && typeof data.model === 'string') {
              ragModel.value = data.model
            }
            if (stage === 'toolcall' && typeof data.tool === 'string') {
              ragToolCalls.value.push({
                server: typeof data.server === 'string' ? data.server : '外部MCP',
                tool: data.tool,
              })
            }
          },
          onHits(source, hits) {
            ragSource.value = source
            if (source === 'knowledge' || source === 'web') ragCandidateCount.value = hits.length
            if (source === 'rerank') ragKept.value = hits.length
            ragHits.value = hits
            if (source === 'faq') ragStep.value = Math.max(ragStep.value, 1)
          },
          onToken(text) {
            aiMessage.typing = false
            aiMessage.text += text
          },
          onDone(result) {
            aiMessage.typing = false
            if (result.conversationId) activeConversationId.value = result.conversationId
            aiMessage.basis = formatCitations(result.citations)
            ragStep.value = 4
            void loadConversations()
          },
          onError(message) {
            aiMessage.typing = false
            aiMessage.text = message
            aiMessage.error = true
            ragError.value = message
            void loadConversations()
          },
        },
      )
    } finally {
      aiMessage.typing = false
      if (!aiMessage.text) {
        aiMessage.text = '没有收到回答，请稍后重试。'
        aiMessage.error = true
      }
      answering.value = false
    }
  }

  return {
    messages,
    conversations,
    activeConversationId,
    historyKeyword,
    webSearch,
    answering,
    selectedKbNames,
    ragQuestion,
    ragStep,
    ragRunId,
    ragHits,
    ragCandidateCount,
    ragKept,
    ragChunkCount,
    ragModel,
    ragError,
    ragSource,
    ragToolCalls,
    filteredConversations,
    kbLabel,
    loadConversations,
    openConversation,
    newChat,
    toggleKb,
    syncSelectedKbs,
    ask,
  }
})
