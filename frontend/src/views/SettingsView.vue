<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import {
  ApiError,
  createMcpServer,
  deleteMcpServer,
  listChannels,
  listMcpServers,
  saveChannel,
  simulateChannel,
  testMcpServer,
  testModelConfig,
  updateMcpServer,
  type McpServerView,
} from '@/api'
import { useSettingsStore } from '@/stores/settings'
import { toast } from '@/utils/toast'

/**
 * 设置页：够用就好，不堆选项。
 * 对话模型不给选项：只留接入表单常显，用户填 Base URL / API Key / 模型名称，
 * 官方 API、中转站、本地模型（OpenAI 兼容端点）都能接；检索流程面板显示填的模型名。
 * 接入表单走真接口（GET/PUT /api/model-configs，免登录单用户）：
 * 打开页面时回填服务端已保存的 Base URL 和模型名；API Key 服务端不回显，
 * 已保存时输入框留空表示不修改。Key 不进前端 store、不持久化。
 * 向量模型是平台提供的本地模型，只读展示，客户无需配置。
 */
const settings = useSettingsStore()

/* 每个功能一个按钮，点哪个只显示哪个区 */
const tabs = [
  { key: 'chat', label: '对话模型' },
  { key: 'embedding', label: '向量模型' },
  { key: 'search', label: '联网搜索' },
  { key: 'external', label: '外部接入' },
] as const
type TabKey = (typeof tabs)[number]['key']
const activeTab = ref<TabKey>('chat')

const cfgUrl = ref('')
const cfgKey = ref('')
const cfgName = ref('')
const saving = ref(false)
const testing = ref(false)
const testResult = ref<{ ok: boolean; message: string } | null>(null)
const searchUrl = ref('')
const searchKey = ref('')
const savingSearch = ref(false)
const searchKeyPlaceholder = computed(() =>
  settings.savedSearchConfig?.hasApiKey
    ? '已保存在服务端，留空表示不修改'
    : 'tvly-...（只保存在服务端）',
)

const keyPlaceholder = computed(() =>
  settings.savedChatConfig?.hasApiKey
    ? '已保存在服务端，留空表示不修改'
    : 'sk-...（只保存在服务端）',
)

async function loadSaved() {
  try {
    const saved = await settings.loadSavedConfig()
    if (saved) {
      cfgUrl.value = saved.baseUrl ?? ''
      cfgName.value = saved.modelName
    }
    if (settings.savedSearchConfig) {
      searchUrl.value = settings.savedSearchConfig.baseUrl ?? ''
    }
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '读取模型配置失败')
  }
}

async function saveSearchCfg() {
  if (!searchKey.value.trim() && !settings.savedSearchConfig?.hasApiKey) {
    toast('不填 Key 就走免费通道；要走 Tavily 再填 Key 保存')
    return
  }
  savingSearch.value = true
  try {
    await settings.saveSearchConfig(searchUrl.value, searchKey.value)
    searchKey.value = ''
    toast('联网搜索配置已保存到服务端')
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '保存失败，请稍后重试')
  } finally {
    savingSearch.value = false
  }
}

onMounted(() => {
  loadSaved()
  loadExternal()
})

/* ---------- 外部接入：外部 MCP + 飞书/钉钉/企业微信/微信/官网 ----------
 * 方向：Knova 作为客户端接外部——连别人提供的 MCP Server 给模型加工具；
 * 渠道是把客服接到各平台机器人上。每个渠道一个按钮区分。 */
const origin = window.location.origin
const channels = [
  { key: 'mcp', label: '外部 MCP' },
  { key: 'feishu', label: '飞书' },
  { key: 'dingtalk', label: '钉钉' },
  { key: 'wecom', label: '企业微信' },
  { key: 'wechat', label: '微信' },
  { key: 'website', label: '官网' },
] as const
type ChannelKey = (typeof channels)[number]['key']
const activeChannel = ref<ChannelKey>('mcp')

/* 外部 MCP 服务器 */
const mcpServers = ref<McpServerView[]>([])
const mcpName = ref('')
const mcpUrl = ref('')
const mcpToken = ref('')
const mcpBusy = ref(false)
const mcpTestResult = ref<Record<number, string>>({})

async function loadExternal() {
  try {
    mcpServers.value = await listMcpServers()
  } catch { /* 读不到不打扰其他设置 */ }
  try {
    const list = await listChannels()
    for (const c of list) {
      channelForms.value[c.channel] = {
        enabled: c.enabled,
        fields: Object.fromEntries(
          Object.entries(c.config)
            .filter(([k]) => !k.startsWith('has'))
            .map(([k, v]) => [k, typeof v === 'string' ? v : '']),
        ),
        has: Object.fromEntries(
          Object.entries(c.config)
            .filter(([k]) => k.startsWith('has'))
            .map(([k, v]) => [k, v === true]),
        ),
      }
    }
  } catch { /* 同上 */ }
}

async function addMcp() {
  if (!mcpName.value.trim() || !mcpUrl.value.trim()) {
    toast('请填写 MCP 服务器名称和地址 URL')
    return
  }
  mcpBusy.value = true
  try {
    const created = await createMcpServer({
      name: mcpName.value.trim(),
      url: mcpUrl.value.trim(),
      token: mcpToken.value.trim() || undefined,
    })
    mcpName.value = ''
    mcpUrl.value = ''
    mcpToken.value = ''
    toast('已添加，正在测试连接…')
    await testMcp(created.id)
    await loadExternal()
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '添加失败，请稍后重试')
  } finally {
    mcpBusy.value = false
  }
}

async function testMcp(id: number) {
  mcpTestResult.value[id] = '测试中…'
  try {
    const r = await testMcpServer(id)
    mcpTestResult.value[id] = r.message
    await loadExternal()
  } catch (e) {
    mcpTestResult.value[id] = e instanceof ApiError ? e.message : '测试失败'
  }
}

async function toggleMcp(server: McpServerView) {
  try {
    await updateMcpServer(server.id, {
      name: server.name,
      url: server.url,
      enabled: !server.enabled,
    })
    await loadExternal()
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '操作失败')
  }
}

async function removeMcp(id: number) {
  try {
    await deleteMcpServer(id)
    await loadExternal()
    toast('外部 MCP 已删除，模型不再调用它的工具')
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '删除失败')
  }
}

/* 渠道配置表单：密钥服务端打码，留空不改 */
interface ChannelForm {
  enabled: boolean
  fields: Record<string, string>
  has: Record<string, boolean>
}
const channelForms = ref<Record<string, ChannelForm>>({
  feishu: { enabled: false, fields: {}, has: {} },
  dingtalk: { enabled: false, fields: {}, has: {} },
  wecom: { enabled: false, fields: {}, has: {} },
  wechat: { enabled: false, fields: {}, has: {} },
})
const channelFieldDefs: Record<string, { key: string; label: string; secret?: boolean; placeholder: string }[]> = {
  feishu: [
    { key: 'appId', label: 'App ID', placeholder: 'cli_...（飞书开放平台自建应用）' },
    { key: 'appSecret', label: 'App Secret', secret: true, placeholder: '只保存在服务端' },
    { key: 'verificationToken', label: 'Verification Token（可选）', secret: true, placeholder: '事件订阅里配置的校验 Token' },
  ],
  dingtalk: [
    { key: 'appKey', label: 'AppKey / Client ID', placeholder: '钉钉开放平台应用' },
    { key: 'appSecret', label: 'AppSecret / Client Secret', secret: true, placeholder: '只保存在服务端，用于回调验签' },
    { key: 'robotCode', label: '机器人 RobotCode（可选）', placeholder: '企业机器人编码' },
  ],
  wecom: [
    { key: 'corpId', label: '企业 CorpID', placeholder: '企业微信管理后台' },
    { key: 'agentId', label: '应用 AgentId', placeholder: '自建应用 ID' },
    { key: 'secret', label: '应用 Secret', secret: true, placeholder: '只保存在服务端' },
    { key: 'token', label: '回调 Token', secret: true, placeholder: '接收消息配置里自定义' },
    { key: 'encodingAesKey', label: 'EncodingAESKey', secret: true, placeholder: '43 位，接收消息配置里生成' },
  ],
  wechat: [
    { key: 'appId', label: '公众号 AppID', placeholder: '微信公众平台（需企业资质）' },
    { key: 'appSecret', label: '公众号 AppSecret', secret: true, placeholder: '只保存在服务端' },
    { key: 'token', label: '服务器配置 Token', secret: true, placeholder: '公众平台服务器配置里自定义' },
  ],
}
const savingChannel = ref('')
const simulateQuestion = ref<Record<string, string>>({})
const simulateResult = ref<Record<string, string>>({})
const simulating = ref('')

function callbackUrl(channel: string) {
  return `${origin}/api/channels/${channel}/callback`
}

async function saveChannelForm(channel: string) {
  const form = channelForms.value[channel]
  savingChannel.value = channel
  try {
    await saveChannel(channel, form.fields, form.enabled)
    toast('渠道配置已保存到服务端')
    await loadExternal()
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '保存失败，请稍后重试')
  } finally {
    savingChannel.value = ''
  }
}

async function runSimulate(channel: string) {
  const q = (simulateQuestion.value[channel] || '').trim()
  if (!q) {
    toast('先填一个模拟用户问题')
    return
  }
  simulating.value = channel
  simulateResult.value[channel] = '模拟回调处理中…'
  try {
    const r = await simulateChannel(channel, q)
    simulateResult.value[channel] = `机器人回复：${r.reply}\n（${r.note}）`
  } catch (e) {
    simulateResult.value[channel] = e instanceof ApiError ? e.message : '模拟失败'
  } finally {
    simulating.value = ''
  }
}

async function copyText(text: string, label: string) {
  try {
    await navigator.clipboard.writeText(text)
    toast(`${label}已复制`)
  } catch {
    toast('复制失败，请手动选中复制')
  }
}

async function saveModelCfg() {
  if (!cfgName.value.trim()) {
    toast('请填写模型名称')
    return
  }
  saving.value = true
  try {
    await settings.saveChatConfig(cfgUrl.value, cfgKey.value, cfgName.value)
    cfgKey.value = '' // Key 已交服务端，前端立即清掉
    testResult.value = null
    toast('模型配置已保存到服务端')
  } catch (e) {
    toast(e instanceof ApiError ? e.message : '保存失败，请稍后重试')
  } finally {
    saving.value = false
  }
}

/** 真连接测试：后端用当前表单值向模型端点发最小请求，返回成功/失败原因 */
async function testConnection() {
  if (!cfgUrl.value.trim()) {
    toast('请先填写接口地址 Base URL')
    return
  }
  if (!cfgName.value.trim()) {
    toast('请先填写模型名称')
    return
  }
  testing.value = true
  testResult.value = null
  try {
    const r = await testModelConfig({
      id: settings.savedChatConfig?.id,
      baseUrl: cfgUrl.value.trim(),
      apiKey: cfgKey.value.trim() || undefined,
      modelName: cfgName.value.trim(),
    })
    testResult.value = { ok: r.ok, message: r.message }
  } catch (e) {
    testResult.value = {
      ok: false,
      message: e instanceof ApiError ? e.message : '测试失败，请稍后重试',
    }
  } finally {
    testing.value = false
  }
}
</script>

<template>
  <section class="view">
    <div class="page">
      <h2>设置</h2>
      <div class="sub">够用就好，不堆选项</div>
      <div class="tabs">
        <button
          v-for="t in tabs"
          :key="t.key"
          class="tab"
          :class="{ active: activeTab === t.key }"
          @click="activeTab = t.key"
        >
          {{ t.label }}
        </button>
      </div>
      <div v-show="activeTab === 'chat'" class="model-cfg">
        <div class="cfg-title">对话模型接入</div>
        <label>
          接口地址 Base URL
          <input v-model="cfgUrl" placeholder="官方 API / 中转站 / 本地模型地址，如 https://api.deepseek.com/v1" />
        </label>
        <label>
          API Key
          <input v-model="cfgKey" type="password" :placeholder="keyPlaceholder" autocomplete="off" />
        </label>
        <label>
          模型名称
          <input v-model="cfgName" placeholder="如 deepseek-chat / gpt-4o / qwen-plus" />
        </label>
        <p class="cfg-hint">
          官方 API、中转站、本地模型（Ollama / LM Studio / vLLM 的 OpenAI 兼容端点）都能接。
          注意：填 http://localhost:11434/v1 这类本地地址时，服务器访问不到你自己电脑上的模型——
          本地模型需部署在服务器能访问到的机器上，或给它开公网/内网穿透地址。
        </p>
        <p v-if="testResult" class="cfg-result" :class="{ ok: testResult.ok }">{{ testResult.message }}</p>
        <div class="cfg-btns">
          <button class="ghost" :disabled="testing" @click="testConnection">
            {{ testing ? '测试中…' : '测试连接' }}
          </button>
          <button class="primary" :disabled="saving" @click="saveModelCfg">
            {{ saving ? '保存中…' : '保存配置' }}
          </button>
        </div>
      </div>
      <div v-show="activeTab === 'embedding'" class="model-cfg">
        <div class="cfg-title">向量模型</div>
        <div class="doc">
          <span>bge-small-zh（本地）</span>
          <span class="st">平台提供，无需配置</span>
        </div>
        <p class="cfg-hint">
          文档入库和提问检索都用它把文字转成向量，部署在服务器本地，免费、不走外部接口，所以不用填 Key 也没有选项。
        </p>
      </div>
      <div v-show="activeTab === 'search'" class="model-cfg">
        <div class="cfg-title">联网搜索接入（可选）</div>
        <label>
          搜索接口地址（留空默认 Tavily 官方）
          <input v-model="searchUrl" placeholder="https://api.tavily.com" />
        </label>
        <label>
          搜索 API Key
          <input v-model="searchKey" type="password" :placeholder="searchKeyPlaceholder" autocomplete="off" />
        </label>
        <p class="cfg-hint">
          默认走免费免 Key 通道（服务器自建 SearXNG 元搜索），不用填任何东西，聊天页打开「联网搜索」开关即可用；
          免费通道聚合公开搜索引擎，上游可能限流，失败时会明确报错。
          这里填 Tavily 风格 Key（tavily.com 注册有免费额度）后自动切换到更稳定的 Tavily 通道。
          知识库答不上时自动联网查，引用标明网页来源。Key 只保存在服务端，不回显。
        </p>
        <div class="cfg-btns">
          <button class="primary" :disabled="savingSearch" @click="saveSearchCfg">
            {{ savingSearch ? '保存中…' : '保存配置' }}
          </button>
        </div>
      </div>
      <div v-show="activeTab === 'external'" class="model-cfg">
        <div class="cfg-title">外部接入</div>
        <p class="cfg-hint">
          把 Knova 接到外部：连别人提供的 MCP 服务器给模型加工具，或把智能客服接到
          飞书 / 钉钉 / 企业微信 / 微信公众号 / 官网。每个渠道一个按钮，点开单独配。
        </p>
        <div class="tabs channel-tabs">
          <button
            v-for="c in channels"
            :key="c.key"
            class="tab"
            :class="{ active: activeChannel === c.key }"
            @click="activeChannel = c.key"
          >
            {{ c.label }}
          </button>
        </div>

        <!-- 外部 MCP -->
        <div v-show="activeChannel === 'mcp'">
          <p class="cfg-hint">
            添加外部 MCP Server（Streamable HTTP 地址）后点测试连接，工具清单会存下来；
            聊天时模型判断需要就会调用这些工具，结果进回答，右侧流程面板显示调用了哪个工具。
          </p>
          <div v-if="mcpServers.length" class="key-list">
            <div v-for="srv in mcpServers" :key="srv.id" class="mcp-row">
              <div class="key-row">
                <span class="key-name">{{ srv.name }}</span>
                <code>{{ srv.url }}</code>
                <span class="key-meta">{{ srv.enabled ? '已启用' : '已停用' }}{{ srv.hasToken ? ' · 带 Token' : '' }}</span>
                <button class="key-del" @click="testMcp(srv.id)">测试连接</button>
                <button class="key-del" @click="toggleMcp(srv)">{{ srv.enabled ? '停用' : '启用' }}</button>
                <button class="key-del" @click="removeMcp(srv.id)">删除</button>
              </div>
              <div v-if="srv.tools.length" class="tool-chips">
                <span v-for="t in srv.tools" :key="t.name" class="tool-chip" :title="t.description || ''">{{ t.name }}</span>
              </div>
              <p v-if="mcpTestResult[srv.id]" class="cfg-hint">{{ mcpTestResult[srv.id] }}</p>
            </div>
          </div>
          <p v-else class="cfg-hint">还没有外部 MCP 服务器，在下面添加一个。</p>
          <label>
            名称
            <input v-model="mcpName" placeholder="如 高德地图 / 公司内部工具" />
          </label>
          <label>
            MCP 地址 URL
            <input v-model="mcpUrl" placeholder="https://.../mcp（Streamable HTTP）" />
          </label>
          <label>
            Token（可选）
            <input v-model="mcpToken" type="password" placeholder="对方要求鉴权时填，只保存在服务端" autocomplete="off" />
          </label>
          <div class="cfg-btns">
            <button class="primary" :disabled="mcpBusy" @click="addMcp">
              {{ mcpBusy ? '添加中…' : '添加并测试连接' }}
            </button>
          </div>
        </div>

        <!-- 飞书 / 钉钉 / 企业微信 / 微信：配置表单 + 回调地址 + 模拟测试 -->
        <div
          v-for="ch in ['feishu', 'dingtalk', 'wecom', 'wechat']"
          v-show="activeChannel === ch"
          :key="ch"
        >
          <p v-if="ch === 'feishu'" class="cfg-hint">
            飞书开放平台建自建应用、开机器人和「接收消息」事件订阅，把下面回调地址填进事件订阅，
            再填 App ID / Secret 保存。用户在飞书里 @机器人 提问，Knova 查知识库后回复。
          </p>
          <p v-if="ch === 'dingtalk'" class="cfg-hint">
            钉钉开放平台建企业机器人，把下面回调地址填进机器人消息接收地址，再填 AppKey / AppSecret 保存。
            群里 @机器人 提问，Knova 查知识库后通过会话 Webhook 回复。
          </p>
          <p v-if="ch === 'wecom'" class="cfg-hint">
            企业微信管理后台建自建应用，在「接收消息」里填下面回调地址、Token 和 EncodingAESKey（与这里填一致），
            再填 CorpID / AgentId / Secret 保存。员工在企业微信里发消息给应用，Knova 查知识库后回复。
          </p>
          <p v-if="ch === 'wechat'" class="cfg-hint">
            个人微信没有官方接口，第三方协议有封号风险，不支持个人号。
            这里是微信公众号 / 小程序客服接入：需要企业资质的公众号，在公众平台「服务器配置」填下面回调地址和 Token，
            再填 AppID / AppSecret 保存。用户给公众号发消息，Knova 查知识库后回复。
          </p>
          <p class="cfg-hint">
            回调地址（填到平台后台）：<code>{{ callbackUrl(ch) }}</code>
            <button class="key-del" @click="copyText(callbackUrl(ch), '回调地址 ')">复制</button>
            <br />注意：各平台要求回调是公网域名 + HTTPS，当前是 IP + HTTP，买域名绑 HTTPS 后把新地址填过去即可，
            配置和代码不用改。填好凭证保存后生效；没填之前可以用下面模拟测试先验回复逻辑。
          </p>
          <label class="channel-enable">
            <input v-model="channelForms[ch].enabled" type="checkbox" /> 启用该渠道
          </label>
          <label v-for="f in channelFieldDefs[ch]" :key="f.key">
            {{ f.label }}
            <input
              v-model="channelForms[ch].fields[f.key]"
              :type="f.secret ? 'password' : 'text'"
              :placeholder="f.secret && channelForms[ch].has['has' + f.key[0].toUpperCase() + f.key.slice(1)] ? '已保存在服务端，留空表示不修改' : f.placeholder"
              autocomplete="off"
            />
          </label>
          <div class="cfg-btns">
            <button class="primary" :disabled="savingChannel === ch" @click="saveChannelForm(ch)">
              {{ savingChannel === ch ? '保存中…' : '保存配置' }}
            </button>
          </div>
          <div class="access-block">
            <div class="access-head"><span>模拟回调测试</span></div>
            <p class="cfg-hint">不用等平台连通，先模拟一条用户消息，验证收到消息 → 查知识库 → 回复的链路。</p>
            <div class="key-gen">
              <input v-model="simulateQuestion[ch]" placeholder="模拟用户问题，如 资产运维管理系统怎么启动" />
              <button class="primary" :disabled="simulating === ch" @click="runSimulate(ch)">
                {{ simulating === ch ? '处理中…' : '模拟发送' }}
              </button>
            </div>
            <pre v-if="simulateResult[ch]">{{ simulateResult[ch] }}</pre>
          </div>
        </div>

        <!-- 官网 -->
        <div v-show="activeChannel === 'website'">
          <p class="cfg-hint">
            官网接入不用浮窗：在官网放一个「智能客服」按钮或链接，跳到 Knova 客服页面即可，
            访客打开就是聊天页，查的还是同一套知识库。
          </p>
          <div class="access-block">
            <div class="access-head">
              <span>客服页面链接</span>
              <button class="ghost" @click="copyText(origin + '/', '客服链接 ')">复制链接</button>
            </div>
            <pre>{{ origin }}/</pre>
            <p class="cfg-hint">
              官网按钮示例（把链接换成绑域名后的地址）：
            </p>
            <pre>&lt;a href="{{ origin }}/" target="_blank"&gt;智能客服&lt;/a&gt;</pre>
            <p class="cfg-hint">
              也可以在官网单独开一个客服页面，用 iframe 把整页嵌进去（不是浮窗）：
            </p>
            <pre>&lt;iframe src="{{ origin }}/" style="width:100%;height:720px;border:0"&gt;&lt;/iframe&gt;</pre>
          </div>
        </div>
      </div>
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
.page {
  max-width: 820px;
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
  margin-bottom: 18px;
}
/* 功能分区按钮：每个功能一个，点哪个显示哪个 */
.tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 6px;
}
.tab {
  padding: 8px 18px;
  border-radius: 999px;
  border: 1px solid rgba(255, 255, 255, 0.75);
  background: rgba(255, 255, 255, 0.5);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  box-shadow: inset 0 1px 0 #fff;
  font-size: 13.5px;
  color: var(--ink);
  cursor: pointer;
  font-family: inherit;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.tab:hover {
  border-color: var(--accent);
  color: var(--accent);
}
.tab.active {
  background: var(--accent);
  border-color: var(--accent);
  color: #fff;
  font-weight: 600;
}
.doc {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 13px 4px;
  border-bottom: 1px solid var(--line);
  font-size: 13.5px;
}
.doc:last-child {
  border: none;
}
.doc .st {
  margin-left: auto;
  font-size: 12px;
  color: var(--accent);
}
/* 对话模型接入表单（原型 .model-cfg 液态玻璃卡片） */
.model-cfg {
  margin: 14px 0;
  padding: 16px;
  border-radius: 15px;
  background: rgba(255, 255, 255, 0.5);
  backdrop-filter: blur(14px);
  -webkit-backdrop-filter: blur(14px);
  border: 1px solid rgba(255, 255, 255, 0.75);
  box-shadow: inset 0 1px 0 #fff;
}
.cfg-title {
  font-weight: 700;
  font-size: 14px;
  margin-bottom: 12px;
}
.model-cfg label {
  display: block;
  font-size: 12.5px;
  color: var(--muted);
  margin-bottom: 10px;
}
.model-cfg input {
  display: block;
  width: 100%;
  margin-top: 5px;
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
.model-cfg input:focus {
  border-color: rgba(59, 130, 196, 0.6);
  box-shadow: 0 0 0 3px rgba(59, 130, 196, 0.12);
}
.cfg-btns {
  display: flex;
  gap: 10px;
  justify-content: flex-end;
  margin-top: 4px;
}
.cfg-btns .ghost {
  font-size: 13px;
  padding: 7px 14px;
  border-radius: 9px;
  border: 1px solid var(--line);
  background: var(--input-bg);
}
.cfg-btns .ghost:hover {
  border-color: var(--accent);
  color: var(--accent);
}
.cfg-btns .primary {
  background: var(--accent);
  color: #fff;
  border-radius: 10px;
  padding: 8px 18px;
  font-size: 13px;
}
.cfg-btns .primary:disabled {
  opacity: 0.6;
  cursor: default;
}
.cfg-hint {
  color: var(--muted);
  font-size: 12px;
  line-height: 1.6;
  margin-bottom: 10px;
}
.cfg-result {
  font-size: 12.5px;
  line-height: 1.6;
  margin-bottom: 10px;
  color: #c0392b;
  word-break: break-all;
}
.cfg-result.ok {
  color: #1e8e5a;
}
.cfg-btns .ghost:disabled {
  opacity: 0.6;
  cursor: default;
}
.cfg-note {
  color: #d08a2d;
  font-size: 12.5px;
  margin-bottom: 10px;
}
/* 外部接入区 */
.channel-tabs {
  margin-bottom: 14px;
}
.channel-tabs .tab {
  padding: 6px 14px;
  font-size: 12.5px;
}
.mcp-row {
  border-bottom: 1px solid var(--line);
  padding-bottom: 8px;
  margin-bottom: 4px;
}
.tool-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 4px 2px 8px;
}
.tool-chip {
  background: rgba(59, 130, 196, 0.12);
  color: var(--accent);
  border-radius: 999px;
  padding: 2px 10px;
  font-size: 12px;
}
.channel-enable {
  display: flex !important;
  align-items: center;
  gap: 8px;
  font-size: 13px !important;
  color: var(--ink) !important;
}
.channel-enable input {
  width: auto !important;
  margin: 0 !important;
}
.key-list {
  margin-bottom: 10px;
}
.key-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 2px;
  border-bottom: 1px solid var(--line);
  font-size: 13px;
}
.key-row code,
.access-block code,
.created-key code {
  background: rgba(59, 130, 196, 0.1);
  padding: 2px 7px;
  border-radius: 6px;
  font-size: 12px;
  word-break: break-all;
}
.key-name {
  font-weight: 600;
}
.key-meta {
  margin-left: auto;
  color: var(--muted);
  font-size: 12px;
}
.key-del {
  border: none;
  background: none;
  color: #c0392b;
  font-size: 12.5px;
  cursor: pointer;
  padding: 2px 4px;
}
.key-gen {
  display: flex;
  gap: 10px;
  margin-bottom: 12px;
}
.key-gen input {
  flex: 1;
  padding: 9px 12px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: rgba(255, 255, 255, 0.8);
  font-size: 13px;
  color: var(--ink);
  outline: none;
  font-family: inherit;
}
.key-gen .primary {
  background: var(--accent);
  color: #fff;
  border: none;
  border-radius: 10px;
  padding: 8px 18px;
  font-size: 13px;
  cursor: pointer;
  white-space: nowrap;
}
.key-gen .primary:disabled {
  opacity: 0.6;
  cursor: default;
}
.created-key {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 12px;
  margin-bottom: 14px;
  border-radius: 12px;
  background: rgba(30, 142, 90, 0.08);
  border: 1px solid rgba(30, 142, 90, 0.25);
}
.created-key .cfg-hint {
  width: 100%;
  margin: 0;
}
.created-key .ghost,
.access-head .ghost {
  font-size: 12.5px;
  padding: 5px 12px;
  border-radius: 8px;
  border: 1px solid var(--line);
  background: var(--input-bg);
  cursor: pointer;
}
.created-key .ghost:hover,
.access-head .ghost:hover {
  border-color: var(--accent);
  color: var(--accent);
}
.access-block {
  margin-top: 16px;
}
.access-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-weight: 700;
  font-size: 13.5px;
  margin-bottom: 6px;
}
.access-block pre {
  margin: 0;
  padding: 12px;
  border-radius: 12px;
  background: rgba(28, 43, 58, 0.05);
  border: 1px solid var(--line);
  font-size: 12px;
  line-height: 1.65;
  overflow-x: auto;
  white-space: pre-wrap;
  word-break: break-all;
}
.access-block a {
  color: var(--accent);
}
</style>
