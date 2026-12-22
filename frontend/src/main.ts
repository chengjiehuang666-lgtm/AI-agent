import { createApp } from 'vue'
import { createPinia } from 'pinia'
// Element Plus 按需引入：只带用到的组件样式（下拉菜单、消息提示），
// 不全量引入，包体小很多。主题色在 styles/main.css 里改成品牌橙。
import 'element-plus/es/components/dropdown/style/css'
import 'element-plus/es/components/message/style/css'
import 'vue-element-plus-x/styles/index.css'
import App from './App.vue'
import router from './router'
import './styles/main.css'

const app = createApp(App)
app.use(createPinia()) // 状态管理
app.use(router) // 页面路由
app.mount('#app')
