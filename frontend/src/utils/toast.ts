import { ElMessage } from 'element-plus'

/**
 * 全站统一的轻提示（原型里的黑色 toast）。
 * 用 Element Plus 的 ElMessage 实现，样式在 styles/main.css 里改成原型的样子。
 */
export function toast(message: string) {
  ElMessage({
    message,
    customClass: 'knova-toast',
    duration: 2400,
    offset: 24,
    // 原型里 toast 在底部居中；ElMessage 默认顶部，这里用 CSS 把它挪到底部
  })
}
