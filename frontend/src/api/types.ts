/**
 * 前后端约定的数据结构（类型定义）。
 * 与后端实体/响应一一对应（见 backend/ 各 Controller）：
 * 统一响应 { code, message, data }，code=0 成功。
 */

/** 一条聊天消息（POST /api/chat SSE 流式返回） */
export interface ChatMessage {
  id: number
  role: 'user' | 'ai'
  /** 消息正文。AI 消息流式输出时，这个字段会被逐段追加 */
  text: string
  /** AI 还在等第一个字时为 true，界面显示骨架屏 */
  typing?: boolean
  /** 依据来源：回答引用了哪份文档的哪一段。流式结束才有 */
  basis?: string
  /** 依据来源是否展开 */
  basisOpen?: boolean
  /** 无 Key/请求失败等明确错误提示（不是模型回答） */
  error?: boolean
}

/** 侧边栏里的一条历史对话：GET /api/conversations */
export interface ConversationSummary {
  id: number
  title: string
  createdAt?: string | null
  updatedAt?: string | null
}

/** 历史会话里的一条消息：GET /api/conversations/{id}/messages */
export interface ConversationMessage {
  id: number
  conversationId: number
  role: 'user' | 'assistant'
  content: string
  citations?: Citation[] | null
  createdAt?: string | null
}

/** 回答引用：done / citation 事件与历史消息 citations 字段 */
export interface Citation {
  index?: number
  source?: string
  documentName?: string
  chunkIndex?: number
  score?: number
  question?: string
  /** 网页来源（source=web） */
  title?: string
  url?: string
}

/** 检索命中分片：hits / rerank 事件，右侧流程面板展示真实分数 */
export interface RagHit {
  chunkId?: number
  documentName: string
  chunkIndex?: number
  score: number
  content?: string
  question?: string
  title?: string
  url?: string
}

/** 一个知识库：GET /api/knowledge-bases */
export interface KnowledgeBase {
  id: number
  name: string
  description: string | null
  createdBy: number | null
  createdAt: string | null
  updatedAt: string | null
}

/** 文档处理状态：PENDING → PARSING → EMBEDDING → DONE / FAILED */
export type DocumentStatus = 'PENDING' | 'PARSING' | 'EMBEDDING' | 'DONE' | 'FAILED'

/** 知识库里的一份文档：GET /api/documents（仅管理员） */
export interface KbDocument {
  id: number
  knowledgeBaseId: number
  fileName: string
  fileSize: number | null
  contentType: string | null
  status: DocumentStatus
  errorMessage: string | null
  chunkCount: number | null
  /** 全部分片字符总数（后端列表接口求和），表格「字符数」列 */
  charCount: number | null
  createdAt: string | null
  updatedAt: string | null
}

/** 文档的一个分片：GET /api/documents/{id}/chunks（仅管理员） */
export interface DocumentChunk {
  id: number
  chunkIndex: number
  content: string
  source: string | null
  charCount: number
}

/**
 * 模型配置视图：GET /api/model-configs（仅管理员）。
 * 后端永不回显 API Key，只给 hasApiKey 表示服务端是否已保存。
 */
export interface ModelConfigView {
  id: number
  /** CHAT 对话模型 / EMBEDDING 向量模型 */
  type: string
  provider: string | null
  modelName: string
  baseUrl: string | null
  temperature: number | null
  enabled: boolean | null
  hasApiKey: boolean
}

/** 保存模型配置请求：PUT /api/model-configs（apiKey 传空表示不修改已有 Key） */
export interface ModelConfigSave {
  id?: number
  type: string
  provider?: string
  modelName: string
  baseUrl?: string
  apiKey?: string
  temperature?: number
  enabled?: boolean
}

/** 一次问答流式结束的结果（done 事件） */
export interface AnswerResult {
  conversationId?: number
  messageId?: number
  citations: Citation[]
  hit?: boolean
}

/** 连接测试结果：POST /api/model-configs/test（真请求，含失败原因） */
export interface ModelTestResult {
  ok: boolean
  message: string
  latencyMs: number
}
