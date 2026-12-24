<template>
  <!-- Teleport: 将弹窗挂载到 body 下，避免被父级样式/层级影响 -->
  <Teleport to="body">
    <!-- Transition: 控制弹窗显示/隐藏的动画 -->
    <Transition name="pop">
      <!-- 显示与否完全由父组件传入的 visible 控制 -->
      <div v-if="visible" class="modal-mask" @click.self="close">
        <div class="modal-box">
          <!-- 类型图标 -->
          <div class="modal-icon" :class="type">{{ iconText }}</div>
          <!-- 消息内容 -->
          <p class="modal-message">{{ message }}</p>
          <!-- 确定按钮 -->
          <button class="modal-btn" @click="close">知道了</button>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<script setup>
import { computed } from 'vue'

// 父组件传入的参数
const props = defineProps({
  // 是否显示
  visible: {
    type: Boolean,
    default: false
  },
  // 弹窗内容文本
  message: {
    type: String,
    default: ''
  },
  // 类型: success-成功 error-失败 info-提示
  type: {
    type: String,
    default: 'info'
  }
})

// 通知父组件关闭（父组件需将 visible 置为 false）
const emit = defineEmits(['update:visible'])

// 根据类型显示不同的图标文字
const iconText = computed(() => {
  switch (props.type) {
    case 'success':
      return '✓'
    case 'error':
      return '✕'
    default:
      return '!'
  }
})

// 关闭弹窗
function close() {
  emit('update:visible', false)
}
</script>

<style scoped>
/* 遮罩层 */
.modal-mask {
  position: fixed;
  top: 0;
  left: 0;
  width: 100%;
  height: 100%;
  background: rgba(0, 0, 0, 0.4);
  display: flex;
  justify-content: center;
  align-items: center;
  z-index: 9999;
}

/* 弹窗主体 */
.modal-box {
  width: 320px;
  background: white;
  border-radius: 10px;
  box-shadow: 0 8px 30px rgba(0, 0, 0, 0.2);
  padding: 30px 24px 24px;
  text-align: center;
}

/* 图标 */
.modal-icon {
  width: 48px;
  height: 48px;
  line-height: 48px;
  margin: 0 auto 12px;
  border-radius: 50%;
  font-size: 22px;
  color: white;
  text-align: center;
}

.modal-icon.success {
  background: #67c23a;
}

.modal-icon.error {
  background: #f56c6c;
}

.modal-icon.info {
  background: #409eff;
}

/* 消息文本 */
.modal-message {
  font-size: 14px;
  color: #333;
  line-height: 1.6;
  word-break: break-word;
  margin: 0 0 24px;
}

/* 按钮 */
.modal-btn {
  width: 100%;
  padding: 10px;
  border: none;
  border-radius: 5px;
  background: #409eff;
  color: white;
  font-size: 14px;
  cursor: pointer;
}

.modal-btn:hover {
  opacity: 0.85;
}

/* ---------- 过渡动画 ---------- */
.pop-enter-active,
.pop-leave-active {
  transition: opacity 0.3s ease;
}

.pop-enter-from,
.pop-leave-to {
  opacity: 0;
}

/* 弹窗主体缩放动画 */
.pop-enter-active .modal-box,
.pop-leave-active .modal-box {
  transition: transform 0.3s ease;
}

.pop-enter-from .modal-box,
.pop-leave-to .modal-box {
  transform: scale(0.85);
}
</style>
