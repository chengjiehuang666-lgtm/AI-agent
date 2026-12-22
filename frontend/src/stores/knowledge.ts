import { ref } from 'vue'
import { defineStore } from 'pinia'
import {
  ApiError,
  createKnowledgeBase,
  deleteDocument,
  deleteKnowledgeBase,
  listDocuments,
  listKnowledgeBases,
  uploadDocument,
} from '@/api'
import type { KbDocument, KnowledgeBase } from '@/api/types'

/**
 * 知识库状态（真接口，免登录单用户）：列表/新建/删除/上传/删除文档直接可用。
 */
export const useKnowledgeStore = defineStore('knowledge', () => {
  const knowledgeBases = ref<KnowledgeBase[]>([])
  const documents = ref<KbDocument[]>([])
  const loading = ref(false)
  const uploading = ref(false)
  const documentsForbidden = ref(false)
  let pollTimer: ReturnType<typeof setInterval> | null = null

  async function load() {
    loading.value = true
    try {
      knowledgeBases.value = await listKnowledgeBases()
      await loadDocuments()
    } finally {
      loading.value = false
    }
  }

  async function loadDocuments() {
    try {
      documents.value = await listDocuments()
      documentsForbidden.value = false
    } catch (e) {
      if (e instanceof ApiError && e.status === 403) {
        documents.value = []
        documentsForbidden.value = true
      } else {
        throw e
      }
    }
    syncPolling()
  }

  /** 有文档还在处理中就每 2 秒刷一次状态，全部 DONE/FAILED 后停 */
  function syncPolling() {
    const busy = documents.value.some((d) => d.status !== 'DONE' && d.status !== 'FAILED')
    if (busy && !pollTimer) {
      pollTimer = setInterval(() => {
        loadDocuments().catch(() => undefined)
      }, 2000)
    } else if (!busy && pollTimer) {
      clearInterval(pollTimer)
      pollTimer = null
    }
  }

  async function createKb(name: string, description: string) {
    const kb = await createKnowledgeBase(name, description)
    knowledgeBases.value.unshift(kb)
    return kb
  }

  async function removeKb(id: number) {
    await deleteKnowledgeBase(id)
    knowledgeBases.value = knowledgeBases.value.filter((kb) => kb.id !== id)
    documents.value = documents.value.filter((d) => d.knowledgeBaseId !== id)
  }

  /** 真上传：后端异步解析分片向量化，上传后靠轮询看状态流转 */
  async function upload(knowledgeBaseId: number, file: File) {
    uploading.value = true
    try {
      const doc = await uploadDocument(knowledgeBaseId, file)
      documents.value.unshift(doc)
      syncPolling()
      return doc
    } finally {
      uploading.value = false
    }
  }

  async function removeDocument(id: number) {
    await deleteDocument(id)
    documents.value = documents.value.filter((d) => d.id !== id)
  }

  /** 清空本地状态 */
  function reset() {
    knowledgeBases.value = []
    documents.value = []
    documentsForbidden.value = false
    if (pollTimer) {
      clearInterval(pollTimer)
      pollTimer = null
    }
  }

  return {
    knowledgeBases,
    documents,
    loading,
    uploading,
    documentsForbidden,
    load,
    loadDocuments,
    createKb,
    removeKb,
    upload,
    removeDocument,
    reset,
  }
})
