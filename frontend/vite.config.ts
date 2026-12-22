import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// Vite 配置：Vue 插件 + @ 路径别名（@ 指向 src，省去 ../../..）
export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    // 本地开发时把 /api 转发到后端（Spring Boot 默认 8080），解决跨域。
    // 本地开发时把 /api 转发到后端（Spring Boot 默认 8080），解决跨域。
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
})
