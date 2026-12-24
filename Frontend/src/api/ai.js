import axios from 'axios'

/**
 * AI 助手专用请求实例
 * <p>
 * 单独创建而不复用 api/bike.js 的实例，唯一原因是【超时时间】：
 * 普通接口都是数据库查询，5 秒足够；而 AI 对话需要调用大模型，
 * 首字响应通常几秒、含工具调用时可能 10~30 秒。
 * 若沿用 5 秒超时，会出现「后端其实成功了、前端却报超时」的假故障。
 * 这里放宽到 60 秒，与后端 application.yaml 中的 timeout 保持一致。
 */
const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 60000
})

/**
 * AI 对话（自然语言查车）
 * @param {Array<{role: string, content: string}>} messages
 *        完整对话历史，按时间正序；最后一条必须是用户的最新提问。
 *        后端无状态，多轮上下文由前端维护并整段提交。
 * @returns {Promise<{data: {reply: string}}>} reply 为 AI 的回答文本
 */
export function chatWithAi(messages) {
    return request.post('/api/ai/chat', { messages })
}
