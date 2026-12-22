/**
 * API 层：页面和 store 只调用这里的函数，不直接碰数据来源。
 *
 * 已接真后端（相对路径 /api，部署时 nginx 反代到 Spring Boot，免登录单用户）：
 *   知识库、文档、模型配置、历史会话、POST /api/chat SSE 流式问答
 *   （阶段事件/检索命中/引用同通道；无对话模型 Key 时后端发明确 error 事件）。
 */
import type {
  AnswerResult,
  Citation,
  ConversationMessage,
  ConversationSummary,
  DocumentChunk,
  KbDocument,
  KnowledgeBase,
  ModelConfigSave,
  ModelConfigView,
  ModelTestResult,
  RagHit,
} from './types'

/** 接口错误：带 HTTP 状态码和后端返回的中文 message，页面直接展示 message */
export class ApiError extends Error {
  status: number
  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

/**
 * 空间隔离 token：每个浏览器/exe 首次打开生成随机 token 存 localStorage，
 * 后端按 token 建独立空间（历史/知识库/文档/配置互不可见）。
 * URL 带 ?ws=<token> 时固定为该 token（原管理员固定入口用），存好后去掉参数。
 */
function workspaceToken(): string {
  const KEY = 'knova-workspace-token'
  const fromUrl = new URLSearchParams(location.search).get('ws')
  if (fromUrl && /^[A-Za-z0-9_-]{16,128}$/.test(fromUrl)) {
    localStorage.setItem(KEY, fromUrl)
    const url = new URL(location.href)
    url.searchParams.delete('ws')
    history.replaceState(null, '', url.toString())
    return fromUrl
  }
  let token = localStorage.getItem(KEY)
  if (!token) {
    token = (crypto.randomUUID ? crypto.randomUUID() : String(Date.now()) + Math.random())
      .replace(/[^A-Za-z0-9_-]/g, '') + Math.random().toString(36).slice(2, 10)
    localStorage.setItem(KEY, token)
  }
  return token
}

/**
 * 统一请求封装：拆统一响应 { code, message, data }。免登录，带空间隔离 token。
 */
async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers)
  headers.set('X-Workspace-Token', workspaceToken())
  if (init.body && !(init.body instanceof FormData)) {
    headers.set('Content-Type', 'application/json')
  }
  let res: Response
  try {
    res = await fetch(path, { ...init, headers })
  } catch {
    throw new ApiError(0, '网络连接失败，请检查网络后重试')
  }
  const body = (await res.json().catch(() => null)) as
    | { code: number; message: string; data: T }
    | null
  if (!res.ok || !body || body.code !== 0) {
    const message = body?.message || `请求失败（${res.status}）`
    throw new ApiError(res.status, message)
  }
  return body.data
}

/* ---------- 真接口：知识库 ---------- */

/** 知识库列表。GET /api/knowledge-bases */
export function listKnowledgeBases(): Promise<KnowledgeBase[]> {
  return request('/api/knowledge-bases')
}

/** 新建知识库。POST /api/knowledge-bases */
export function createKnowledgeBase(name: string, description: string): Promise<KnowledgeBase> {
  return request('/api/knowledge-bases', {
    method: 'POST',
    body: JSON.stringify({ name, description }),
  })
}

/** 删除知识库（连同文档和分片）。DELETE /api/knowledge-bases/{id} */
export function deleteKnowledgeBase(id: number): Promise<void> {
  return request(`/api/knowledge-bases/${id}`, { method: 'DELETE' })
}

/* ---------- 真接口：文档 ---------- */

/** 文档列表（可按知识库过滤）。GET /api/documents */
export function listDocuments(knowledgeBaseId?: number): Promise<KbDocument[]> {
  const q = knowledgeBaseId ? `?knowledgeBaseId=${knowledgeBaseId}` : ''
  return request(`/api/documents${q}`)
}

/**
 * 上传文档。POST /api/documents/upload（multipart：knowledgeBaseId + file）
 * 后端落盘后异步解析→分片→向量化，返回的文档状态先是 PENDING，
 * 页面轮询 listDocuments 看状态流转到 DONE / FAILED。
 */
export function uploadDocument(knowledgeBaseId: number, file: File): Promise<KbDocument> {
  const form = new FormData()
  form.append('knowledgeBaseId', String(knowledgeBaseId))
  form.append('file', file)
  return request('/api/documents/upload', { method: 'POST', body: form })
}

/** 删除文档（先删分片退出检索）。DELETE /api/documents/{id} */
export function deleteDocument(id: number): Promise<void> {
  return request(`/api/documents/${id}`, { method: 'DELETE' })
}

/** 分片预览：某文档全部分片（序号/字数/正文）。GET /api/documents/{id}/chunks */
export function listDocumentChunks(id: number): Promise<DocumentChunk[]> {
  return request(`/api/documents/${id}/chunks`)
}

/* ---------- 真接口：模型配置（Key 只进不出） ---------- */

/** 模型配置列表，响应不含 API Key。GET /api/model-configs */
export function listModelConfigs(): Promise<ModelConfigView[]> {
  return request('/api/model-configs')
}

/** 保存模型配置（有 id 更新、无 id 新增；apiKey 传空不修改）。PUT /api/model-configs */
export function saveModelConfig(payload: ModelConfigSave): Promise<ModelConfigView> {
  return request('/api/model-configs', { method: 'PUT', body: JSON.stringify(payload) })
}

/**
 * 真连接测试：POST /api/model-configs/test。
 * 后端用表单当前地址/Key/模型名向 OpenAI 兼容端点发最小请求，
 * 官方 API、中转站、本地模型（Ollama/LM Studio/vLLM）通用；apiKey 留空用已保存的。
 */
export function testModelConfig(payload: {
  id?: number
  baseUrl: string
  apiKey?: string
  modelName: string
}): Promise<ModelTestResult> {
  return request('/api/model-configs/test', { method: 'POST', body: JSON.stringify(payload) })
}

/* ---------- 真接口：联网搜索配置状态 ---------- */

/** 联网搜索配没配 Key（不回显 Key）。GET /api/search-config/status */
export function getSearchConfigStatus(): Promise<{ configured: boolean; mode?: 'free' | 'tavily' }> {
  return request('/api/search-config/status')
}

/* ---------- 真接口：历史会话 ---------- */

/** 历史对话列表。GET /api/conversations */
export function listConversations(): Promise<ConversationSummary[]> {
  return request('/api/conversations')
}

/** 某个会话的全部消息。GET /api/conversations/{id}/messages */
export function listConversationMessages(id: number): Promise<ConversationMessage[]> {
  return request(`/api/conversations/${id}/messages`)
}

/* ---------- 真接口：SSE 流式问答 ---------- */

/** 后端 SSE 事件回调：stage 阶段 / hits 检索命中 / token 回答片段 / done / error */
export interface ChatStreamHandlers {
  onStage?: (stage: string, data: Record<string, unknown>) => void
  onHits?: (source: string, hits: RagHit[]) => void
  onToken?: (text: string) => void
  onDone?: (result: AnswerResult) => void
  onError?: (message: string) => void
}

/**
 * 提问并流式接收回答。POST /api/chat（免登录）。
 * fetch 手工解析 SSE（EventSource 不支持 POST）：
 * stage 事件驱动右侧检索流程面板，token 逐段追加回答，done 带引用，
 * error 是后端明确报错（如对话模型未配置 Key），绝不拿假回答兜底。
 */
export async function streamChat(
  payload: { question: string; conversationId?: number | null; knowledgeBaseIds?: number[]; webSearch?: boolean },
  handlers: ChatStreamHandlers,
): Promise<void> {
  const headers = new Headers({ 'Content-Type': 'application/json', Accept: 'text/event-stream', 'X-Workspace-Token': workspaceToken() })
  let res: Response
  try {
    res = await fetch('/api/chat', {
      method: 'POST',
      headers,
      body: JSON.stringify({
        question: payload.question,
        conversationId: payload.conversationId ?? undefined,
        knowledgeBaseIds: payload.knowledgeBaseIds?.length ? payload.knowledgeBaseIds : undefined,
        webSearch: payload.webSearch || undefined,
      }),
    })
  } catch {
    handlers.onError?.('网络连接失败，请检查网络后重试')
    return
  }
  if (!res.ok || !res.body) {
    const body = (await res.json().catch(() => null)) as { message?: string } | null
    handlers.onError?.(body?.message || `提问失败（${res.status}）`)
    return
  }

  const reader = res.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let eventName = 'message'
  let dataLines: string[] = []

  const dispatch = () => {
    if (!dataLines.length) return
    const raw = dataLines.join('\n')
    dataLines = []
    let data: Record<string, unknown>
    try {
      data = JSON.parse(raw) as Record<string, unknown>
    } catch {
      return
    }
    if (eventName === 'stage') {
      handlers.onStage?.(String(data.stage ?? ''), data)
      if (data.stage === 'rerank' && Array.isArray(data.hits)) {
        handlers.onHits?.('rerank', data.hits as RagHit[])
      }
    } else if (eventName === 'hits') {
      handlers.onHits?.(String(data.source ?? ''), (data.hits as RagHit[]) ?? [])
    } else if (eventName === 'token') {
      handlers.onToken?.(String(data.text ?? ''))
    } else if (eventName === 'done') {
      handlers.onDone?.({
        conversationId: data.conversationId as number | undefined,
        messageId: data.messageId as number | undefined,
        citations: (data.citations as Citation[]) ?? [],
        hit: data.hit as boolean | undefined,
      })
    } else if (eventName === 'error') {
      handlers.onError?.(String(data.message ?? '问答处理失败'))
    }
    eventName = 'message'
  }

  for (;;) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    let nl: number
    while ((nl = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, nl).replace(/\r$/, '')
      buffer = buffer.slice(nl + 1)
      if (line === '') dispatch()
      else if (line.startsWith('event:')) eventName = line.slice(6).trim()
      else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
    }
  }
  dispatch()
}

/* ---------- 真接口：外部接入（外部 MCP + 渠道配置） ---------- */

export interface McpToolView {
  name: string
  description?: string
  inputSchema?: Record<string, unknown>
}

export interface McpServerView {
  id: number
  name: string
  url: string
  hasToken: boolean
  enabled: boolean
  tools: McpToolView[]
}

export function listMcpServers(): Promise<McpServerView[]> {
  return request('/api/external/mcp-servers')
}

export function createMcpServer(body: { name: string; url: string; token?: string }): Promise<McpServerView> {
  return request('/api/external/mcp-servers', { method: 'POST', body: JSON.stringify(body) })
}

export function updateMcpServer(
  id: number,
  body: { name: string; url: string; token?: string; enabled?: boolean },
): Promise<McpServerView> {
  return request(`/api/external/mcp-servers/${id}`, { method: 'PUT', body: JSON.stringify(body) })
}

export function deleteMcpServer(id: number): Promise<void> {
  return request(`/api/external/mcp-servers/${id}`, { method: 'DELETE' })
}

export function testMcpServer(id: number): Promise<{ ok: boolean; message: string; tools: McpToolView[] }> {
  return request(`/api/external/mcp-servers/${id}/test`, { method: 'POST' })
}

export interface ChannelView {
  channel: string
  enabled: boolean
  config: Record<string, string | boolean>
}

export function listChannels(): Promise<ChannelView[]> {
  return request('/api/external/channels')
}

export function saveChannel(
  channel: string,
  config: Record<string, string>,
  enabled: boolean,
): Promise<ChannelView> {
  return request(`/api/external/channels/${channel}`, {
    method: 'PUT',
    body: JSON.stringify({ config, enabled }),
  })
}

export function simulateChannel(
  channel: string,
  question: string,
): Promise<{ channel: string; question: string; reply: string; hit: boolean; note: string }> {
  return request(`/api/external/channels/${channel}/simulate`, {
    method: 'POST',
    body: JSON.stringify({ question }),
  })
}
