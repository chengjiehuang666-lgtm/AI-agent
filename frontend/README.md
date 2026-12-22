# Knova 前端（Day-1 骨架）

AI 知识库智能客服的前端，Vue 3 + TypeScript + Vite，独立工程，与后端（Spring Boot，后续建）分开开发、只通过 REST + SSE 通信。
界面由原型 `../prototype/simple.html` 原样移植：浅中性底、橙色唯一强调色、巨型淡色 K 水印、交互点阵背景。

## 怎么跑

```bash
cd frontend
npm install     # 第一次才需要，装依赖
npm run dev     # 开发模式，打开终端里显示的地址（默认 http://localhost:5173）
npm run build   # 类型检查 + 打包，产物在 dist/
npm run preview # 本地预览打包产物
```

需要 Node.js 18 以上（开发机实测 Node 24 / npm 10）。

## 目录结构（面试讲解顺序）

```
frontend/
├── index.html                  入口页，只有一个 #app 挂载点
├── vite.config.ts              Vite 配置：@ 别名、/api 代理到后端 8080（接真接口时生效）
└── src/
    ├── main.ts                 应用入口：装 Pinia、Router，引入组件库样式
    ├── App.vue                 外壳：侧边栏 + 点阵背景 + 顶栏 + 当前页面
    ├── router/index.ts         三个路由：/chat 对话、/kb 知识库、/settings 设置
    ├── views/                  三个页面
    │   ├── ChatView.vue        对话：欢迎区、消息流、输入区
    │   ├── KnowledgeView.vue   知识库：列表、上传进度、最近文档
    │   └── SettingsView.vue    设置：简单行列表
    ├── components/
    │   ├── AppSidebar.vue      窄侧边栏（可收起、历史可搜索/折叠、底部导航固定）
    │   └── DotGridBackground.vue 交互点阵背景（Canvas 手写，鼠标靠近变橙放大）
    ├── stores/                 Pinia 状态（跨页面共享的数据）
    │   ├── chat.ts             消息流、历史对话、联网搜索、选中的知识库
    │   └── knowledge.ts        知识库列表、文档、上传进度
    ├── api/
    │   ├── types.ts            前后端约定的数据结构
    │   └── index.ts            API 层：页面只调这里的函数
    ├── mock/data.ts            演示假数据（与原型内容一致）
    ├── styles/main.css         设计变量（颜色）+ Element Plus 主题覆盖
    └── utils/toast.ts          全站统一轻提示
```

## 接口状态（2026-12-20 前端接真接口）

已接真后端（`src/api/index.ts`，相对路径 `/api`，部署时 nginx 反代）：
登录/注册（JWT 存 localStorage、刷新恢复、401 自动退出）、知识库列表/新建/删除、
文档列表/上传/删除（上传后轮询处理状态）、模型配置读取/保存（Key 只进不出）。
其中新建/删除知识库、文档和模型配置接口仅管理员，普通用户界面会隐藏入口并说明。

仍是演示（后端还没有接口，界面上有「演示」标注）：历史对话、推荐问题、
对话问答（缺对话模型 API Key，`streamAnswer` 仍是预置文案逐字回调）、转人工。
接通问答时把 `streamAnswer` 换成读 SSE 流逐段回调，签名不变。
本地开发跨域由 `vite.config.ts` 的 proxy 转发到后端 8080。

## 技术选型说明

- **Vue 3（组合式 API）+ TypeScript + Vite**：方案既定，代码按"能讲清"组织，不套后台模板。
- **Pinia**：只放跨页面共享状态（对话、知识库）；页面私有状态留在页面里。
- **Vue Router**：三个页面三个路由，顶栏标题由路由 meta 决定。
- **Element Plus**：按需引入，只用了下拉菜单（选择知识库）和消息提示（toast），
  主题主色在 `styles/main.css` 里通过 CSS 变量换成品牌橙 `#d96c33`。
  其余界面是手写样式，为的是和原型像素级一致。
- **Element Plus X（vue-element-plus-x 2.0.3）**：已集成，当前用在 AI 回答的打字动画
  （`Bubble` 的 loading 态，圆点颜色已调成品牌橙）。
  它的 `BubbleList / XSender / Conversations` 等组件会改变原型布局，暂未采用；
  后续做 Markdown 渲染、思考链时再评估引入。版本与 Vue 3.5 / Element Plus 2.14 兼容，构建无冲突。

## 与原型的关系

**没变的**：全部文案与数据、颜色数值、侧边栏结构与折叠行为、K 水印、时段问候、
4 个推荐问题及预置回答、依据来源展开、点阵背景算法（间距/半径/颜色/呼吸波纹）、
联网搜索开关提示语、上传进度节奏、设置行、转人工提示。没有配色切换圆点，
欢迎区没有橙色 Knova 大字，点阵没有星光拖尾，左上角 Knova 是纯文字无图标。

**变了的（都是行为补全，不是改设计）**：

1. 「新对话」不再刷新页面，而是清空消息流回到欢迎区。
2. 「选择知识库」从弹提示变成真下拉：可勾选 3 个知识库，顶栏文案随选择变化
   （默认仍是原型的「产品手册 + 售后政策」）。
3. 三个页面有了真实路由（/chat、/kb、/settings），可收藏、可后退。
4. 打字动画由 Element Plus X 的 Bubble 组件渲染（外观同为橙色三点）。
5. toast 由 Element Plus 的 ElMessage 渲染，样式覆盖成原型的黑色底部条。
6. 原型里未使用的 CSS（橙色大字、Logo 图标等）和未使用的 JS 变量未移植。

**仍是演示的**：附件按钮只弹提示；点历史对话只切换选中态、不加载旧消息；
上传不选真实文件，固定模拟「新品发布说明.pdf」；设置行不可编辑。
