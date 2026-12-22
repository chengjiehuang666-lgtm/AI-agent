import { ref } from 'vue'
import { defineStore } from 'pinia'
import { getSearchConfigStatus, listModelConfigs, saveModelConfig } from '@/api'
import type { ModelConfigView } from '@/api/types'

/**
 * 模型配置：对话模型不给选项下拉，用户自己填接入（官方 API / 中转站 / 本地模型，
 * OpenAI 兼容协议通用）。模型名以用户填的为准，检索流程面板动态读取这里显示，
 * 没填显示「未配置」。
 * 向量模型是平台提供的本地模型，客户无需配置，设置页只读展示，
 * 但字段保留在 store 里供检索流程面板读取显示。
 *
 * 保存走真接口 PUT /api/model-configs（仅管理员）；API Key 只在提交瞬间
 * 经过这里传给服务端，不进 store 状态、不持久化、服务端也不回显。
 */
export const EMBED_MODEL = 'bge-small-zh（本地）'

export const useSettingsStore = defineStore('settings', () => {
  /** 用户填的对话模型名称；空字符串表示未配置 */
  const chatModel = ref('')
  const embedModel = ref(EMBED_MODEL)
  /** 服务端已保存的对话模型配置（不含 Key）；没保存过为 null */
  const savedChatConfig = ref<ModelConfigView | null>(null)
  /** 服务端已保存的联网搜索配置（不含 Key）；没保存过为 null */
  const savedSearchConfig = ref<ModelConfigView | null>(null)
  /** 联网搜索是否已配置 Key（状态接口，不回显 Key） */
  const searchConfigured = ref(true)
  /** 联网搜索通道：free 免费免 Key（默认）/ tavily 填了 Key */
  const searchMode = ref<'free' | 'tavily'>('free')

  function applySaved(config: ModelConfigView) {
    savedChatConfig.value = config
    chatModel.value = config.modelName
  }

  /** 从服务端读已保存配置（仅管理员能调，失败由页面提示） */
  async function loadSavedConfig() {
    const list = await listModelConfigs()
    const chat = list.find((c) => c.type === 'CHAT' && c.enabled) ?? list.find((c) => c.type === 'CHAT')
    if (chat) applySaved(chat)
    const search = list.find((c) => c.type === 'SEARCH' && c.enabled) ?? list.find((c) => c.type === 'SEARCH')
    if (search) {
      savedSearchConfig.value = search
      searchConfigured.value = search.hasApiKey
    }
    return chat ?? null
  }

  /** 保存「对话模型接入」到服务端；apiKey 传空表示不修改服务端已存的 Key */
  async function saveChatConfig(baseUrl: string, apiKey: string, modelName: string) {
    const saved = await saveModelConfig({
      id: savedChatConfig.value?.id,
      type: 'CHAT',
      provider: 'custom',
      modelName: modelName.trim(),
      baseUrl: baseUrl.trim(),
      apiKey: apiKey.trim() || undefined,
      enabled: true,
    })
    applySaved(saved)
    return saved
  }

  /** 保存「联网搜索接入」（Tavily 风格）；apiKey 传空表示不修改服务端已存的 Key */
  async function saveSearchConfig(baseUrl: string, apiKey: string) {
    const saved = await saveModelConfig({
      id: savedSearchConfig.value?.id,
      type: 'SEARCH',
      provider: 'tavily',
      modelName: 'tavily-search',
      baseUrl: baseUrl.trim(),
      apiKey: apiKey.trim() || undefined,
      enabled: true,
    })
    savedSearchConfig.value = saved
    searchConfigured.value = saved.hasApiKey
    return saved
  }

  /** 查联网搜索配置状态（普通用户也能查，只回 configured 布尔） */
  async function loadSearchStatus() {
    try {
      const r = await getSearchConfigStatus()
      searchConfigured.value = r.configured
      searchMode.value = r.mode ?? 'free'
    } catch {
      searchConfigured.value = true
      searchMode.value = 'free'
    }
    return searchMode.value
  }

  return {
    chatModel, embedModel, savedChatConfig, loadSavedConfig, saveChatConfig,
    savedSearchConfig, searchConfigured, searchMode, saveSearchConfig, loadSearchStatus,
  }
})
