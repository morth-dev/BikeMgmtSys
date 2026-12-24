<template>
  <!-- ===================================================================
       AI 助手 (AiChat.vue) —— AI 助手 / 自然语言查车
       自上而下三块内容：
       ① 说明卡 intro-card    能力边界与示例问题（未开始对话时展示引导）
       ② 对话区 msg-list      用户/AI 消息气泡，自动滚到底部
       ③ 输入区 input-area    多行输入 + 发送（Enter 发送 / Shift+Enter 换行）
       =================================================================== -->
  <div class="ai-chat">
    <!-- ============ ① 说明卡：能力边界 + 示例问题 ============ -->
    <el-card shadow="never" class="intro-card">
      <div class="intro-body">
        <div class="intro-icon">
          <el-icon :size="26"><Service /></el-icon>
        </div>
        <div class="intro-text">
          <div class="intro-title">AI 助手 · 自然语言查车</div>
          <div class="intro-desc">
            用日常说话的方式查询车辆信息，例如「现在有几辆车」「哪些车可以租」。
            助手只能查询、不能修改数据。
          </div>
        </div>
        <el-button
          v-if="messages.length > 0"
          :icon="Delete"
          :disabled="sending"
          @click="handleClear"
        >
          清空对话
        </el-button>
      </div>

      <!-- 示例问题：点击即填入输入框，降低使用门槛 -->
      <div v-if="messages.length === 0" class="suggest-list">
        <span class="suggest-label">试试这样问：</span>
        <el-tag
          v-for="item in suggestions"
          :key="item"
          class="suggest-tag"
          effect="plain"
          @click="applySuggestion(item)"
        >
          {{ item }}
        </el-tag>
      </div>
    </el-card>

    <!-- ============ ② 对话区 ============ -->
    <el-card shadow="never" class="chat-card">
      <div ref="listRef" v-loading="sending" class="msg-list">
        <!-- 未开始对话：居中的引导提示 -->
        <div v-if="messages.length === 0" class="empty-tip">
          <el-icon :size="40" class="empty-icon"><ChatDotRound /></el-icon>
          <p>还没有对话内容，在下方输入你的问题开始查询吧</p>
        </div>

        <!-- 消息气泡：按 role 区分左右与配色 -->
        <div
          v-for="(msg, index) in messages"
          :key="index"
          class="msg-row"
          :class="msg.role === 'user' ? 'is-user' : 'is-ai'"
        >
          <div class="msg-avatar" :class="msg.role === 'user' ? 'avatar-user' : 'avatar-ai'">
            <el-icon :size="16">
              <User v-if="msg.role === 'user'" />
              <Service v-else />
            </el-icon>
          </div>
          <!-- 纯文本渲染：后端已约束模型不使用 Markdown，这里保留换行即可 -->
          <div class="msg-bubble">{{ msg.content }}</div>
        </div>

        <!-- 等待回复的占位气泡（后端在思考或调用查车工具） -->
        <div v-if="sending" class="msg-row is-ai">
          <div class="msg-avatar avatar-ai">
            <el-icon :size="16"><Service /></el-icon>
          </div>
          <div class="msg-bubble bubble-loading">
            <span class="dot" />
            <span class="dot" />
            <span class="dot" />
            <span class="loading-text">正在查询车辆数据…</span>
          </div>
        </div>
      </div>

      <!-- ============ ③ 输入区 ============ -->
      <div class="input-area">
        <el-input
          v-model="input"
          type="textarea"
          :rows="3"
          resize="none"
          maxlength="500"
          show-word-limit
          :disabled="sending"
          placeholder="输入你的问题，例如：现在有几辆可租的车？（Enter 发送，Shift + Enter 换行）"
          @keydown.enter="handleEnter"
        />
        <div class="input-actions">
          <span class="input-hint">
            共 {{ messages.length }} 条对话，仅保留最近 20 条作为上下文
          </span>
          <el-button
            type="primary"
            :icon="Promotion"
            :loading="sending"
            :disabled="!canSend"
            @click="handleSend"
          >
            发送
          </el-button>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 数据源：messages 为完整对话历史，多轮上下文由前端维护并整段提交给后端
   ② handleSend：把用户输入追加进历史后调用 /api/ai/chat，再把回复追加进历史
   ③ handleEnter：Enter 发送、Shift+Enter 换行
   ④ scrollToBottom：新消息后滚到底部
   ⑤ errorMessage：统一解析后端 {code, message} 结构
   ================================================== */
import { ref, computed, nextTick } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Service, User, ChatDotRound, Promotion, Delete
} from '@element-plus/icons-vue'
import { chatWithAi } from '../../api/ai.js'

/* ---------- ① 数据源 ---------- */
/**
 * 完整对话历史：[{ role: 'user' | 'assistant', content: string }]
 * 每次请求都把整段历史发给后端 —— 后端无状态，靠这个数组实现多轮追问。
 */
const messages = ref([])

const input = ref('')
const sending = ref(false)
const listRef = ref(null)

/** 示例问题（均对应当前系统真实支持的查询能力） */
const suggestions = [
  '现在共有多少辆车？',
  '哪些车可以租？',
  '各类型分别有多少辆车？',
  '正在维修的车有哪些？',
  '已报废的车有几辆？'
]

/** 输入非空且不在发送中才允许提交 */
const canSend = computed(() => input.value.trim().length > 0 && !sending.value)

/* ---------- ② 发送 ---------- */
const handleSend = async () => {
  const question = input.value.trim()
  if (!question || sending.value) {
    return
  }

  // 先把用户提问追加进历史（立刻上屏，不等接口返回）
  messages.value.push({ role: 'user', content: question })
  input.value = ''
  sending.value = true
  await scrollToBottom()

  try {
    // 提交整段历史，由模型自行判断是否需要调用查车工具
    const res = await chatWithAi(messages.value)
    const reply = res.data?.reply

    if (!reply) {
      ElMessage.error('AI 未返回内容，请重试')
      return
    }
    messages.value.push({ role: 'assistant', content: reply })
    await scrollToBottom()
  } catch (error) {
    ElMessage.error(errorMessage(error))
    // 失败时移除本轮提问，避免历史里留下「没有回复的问题」影响后续上下文
    messages.value.pop()
    input.value = question
  } finally {
    sending.value = false
  }
}

/* Enter 发送 / Shift+Enter 换行 */
const handleEnter = (event) => {
  if (event.shiftKey) {
    return // 允许换行，交由 textarea 默认行为处理
  }
  event.preventDefault()
  handleSend()
}

/* 点击示例问题：直接填入并发送，减少一次点击 */
const applySuggestion = (text) => {
  input.value = text
  handleSend()
}

/* ---------- ③ 清空对话 ---------- */
const handleClear = () => {
  ElMessageBox.confirm('确定清空当前对话吗？清空后上下文将重置。', '提示', {
    confirmButtonText: '清空',
    cancelButtonText: '取消',
    type: 'warning'
  })
    .then(() => {
      messages.value = []
      input.value = ''
      ElMessage.success('对话已清空')
    })
    .catch(() => {}) // 用户取消，无需处理
}

/* ---------- ④ 滚动到底部 ---------- */
const scrollToBottom = async () => {
  await nextTick()
  const el = listRef.value
  if (el) {
    el.scrollTop = el.scrollHeight
  }
}

/* ---------- ⑤ 错误信息解析 ---------- */
/* 后端异常统一返回 {code, message}，优先展示该 message；
   无响应时区分「后端未启动」与「AI 调用超时」两种情况 */
const errorMessage = (error) => {
  if (error.response) {
    return error.response.data?.message || 'AI 助手调用失败'
  }
  if (error.code === 'ECONNABORTED') {
    return 'AI 响应超时，请稍后重试'
  }
  return '无法连接服务器，请检查后端是否启动'
}
</script>

<style scoped>
/* ============ 样式区说明（自上而下对应模板结构） ============
   ① 说明卡  ② 对话区与气泡  ③ 输入区
   ================================================== */
.ai-chat {
  max-width: 960px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

/* ---------- ① 说明卡 ---------- */
.intro-card :deep(.el-card__body) {
  padding: 16px;
}

.intro-body {
  display: flex;
  align-items: center;
  gap: 14px;
}

.intro-icon {
  width: 46px;
  height: 46px;
  flex-shrink: 0;
  border-radius: 12px;
  background: linear-gradient(135deg, #409eff, #6f9dff);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
}

.intro-text {
  flex: 1;
  min-width: 0;
}

.intro-title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
}

.intro-desc {
  margin-top: 4px;
  font-size: 13px;
  color: #909399;
  line-height: 1.6;
}

/* 示例问题标签 */
.suggest-list {
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px dashed #e8eaee;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.suggest-label {
  font-size: 13px;
  color: #909399;
}

.suggest-tag {
  cursor: pointer;
  transition: all 0.2s;
}

.suggest-tag:hover {
  color: #409eff;
  border-color: #409eff;
  background: #ecf5ff;
}

/* ---------- ② 对话区 ---------- */
.chat-card :deep(.el-card__body) {
  padding: 0;
  display: flex;
  flex-direction: column;
}

.msg-list {
  height: 420px;
  overflow-y: auto;
  padding: 20px 16px;
  background: #fafbfc;
}

/* 未开始对话的居中提示 */
.empty-tip {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  color: #c0c4cc;
}

.empty-icon {
  margin-bottom: 12px;
}

.empty-tip p {
  font-size: 14px;
  margin: 0;
}

/* 单条消息：头像 + 气泡 */
.msg-row {
  display: flex;
  gap: 10px;
  margin-bottom: 18px;
}

/* 用户消息靠右：通过反向排列让气泡贴右侧 */
.msg-row.is-user {
  flex-direction: row-reverse;
}

.msg-avatar {
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
}

.avatar-ai {
  background: linear-gradient(135deg, #409eff, #6f9dff);
}

.avatar-user {
  background: #67c23a;
}

.msg-bubble {
  max-width: 72%;
  padding: 10px 14px;
  border-radius: 10px;
  font-size: 14px;
  line-height: 1.75;
  color: #303133;
  /* 保留模型输出中的换行（AI 以「- 」列表形式分行作答） */
  white-space: pre-wrap;
  word-break: break-word;
  background: #fff;
  border: 1px solid #e8eaee;
}

/* 用户气泡：蓝底白字 */
.msg-row.is-user .msg-bubble {
  background: #409eff;
  border-color: #409eff;
  color: #fff;
}

/* 等待回复的动画气泡 */
.bubble-loading {
  display: flex;
  align-items: center;
  gap: 5px;
}

.bubble-loading .dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #409eff;
  animation: blink 1.4s infinite ease-in-out both;
}

.bubble-loading .dot:nth-child(2) {
  animation-delay: 0.2s;
}

.bubble-loading .dot:nth-child(3) {
  animation-delay: 0.4s;
}

.bubble-loading .loading-text {
  margin-left: 6px;
  font-size: 13px;
  color: #909399;
  white-space: nowrap;
}

@keyframes blink {
  0%, 80%, 100% {
    opacity: 0.25;
  }
  40% {
    opacity: 1;
  }
}

/* ---------- ③ 输入区 ---------- */
.input-area {
  border-top: 1px solid #e8eaee;
  padding: 12px 16px 14px;
  background: #fff;
}

.input-area :deep(.el-textarea__inner) {
  border: none;
  box-shadow: none;
  padding: 6px 0;
  font-size: 14px;
  line-height: 1.7;
  resize: none;
}

.input-area :deep(.el-input__count) {
  background: transparent;
}

.input-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8px;
}

.input-hint {
  font-size: 12px;
  color: #c0c4cc;
}
</style>
