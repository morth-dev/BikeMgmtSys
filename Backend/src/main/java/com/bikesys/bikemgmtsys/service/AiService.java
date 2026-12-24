package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.ChatMessageDTO;
import com.bikesys.bikemgmtsys.dto.ChatRequest;
import com.bikesys.bikemgmtsys.exception.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 助手业务层
 * <p>
 * 负责把前端提交的对话历史转成 Spring AI 的消息列表，交给 {@link ChatClient} 处理，
 * 由大模型自行决定是否调用 {@link AiTools} 中的查车工具，最后把回答文本返回前端。
 * <p>
 * 会话策略：<b>无状态</b>。后端不保存任何会话记忆，
 * 多轮上下文完全由前端维护（前端每次把完整历史发上来），
 * 好处是服务端无需考虑会话存储、过期与并发，重启不丢上下文。
 */
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);

    /**
     * 单次请求携带的历史消息条数上限
     * <p>
     * 前端会把整段对话都发上来，若不设上限，聊得越久请求体越大、token 消耗越高，
     * 最终可能超出模型上下文窗口。这里从最新一条往前保留最近 N 条，
     * 既保证多轮连贯，又控制单次成本。
     */
    private static final int MAX_HISTORY_MESSAGES = 20;

    /** 单条消息内容长度上限（防止超长文本撑爆上下文） */
    private static final int MAX_CONTENT_LENGTH = 2000;

    private final ChatClient chatClient;

    public AiService(ChatClient bikeChatClient) {
        this.chatClient = bikeChatClient;
    }

    /**
     * 处理一次对话请求
     * <p>
     * 流程：校验入参 → 裁剪历史 → 组装消息 → 调用模型（模型按需调用查车工具）→ 返回回答文本。
     *
     * @param request 含完整对话历史的请求体
     * @return AI 的回答文本
     */
    public String chat(ChatRequest request) {
        List<Message> messages = buildMessages(request);

        try {
            String answer = chatClient.prompt()
                    .messages(messages)
                    .call()
                    .content();

            if (!StringUtils.hasText(answer)) {
                // 模型偶发返回空内容（如仅触发工具调用但未产出文本），给前端一个可读提示
                return "抱歉，我暂时没有组织好回答，请换个说法再问一次。";
            }
            return answer;
        } catch (BizException e) {
            // 工具内部抛出的参数类错误（如类型名不存在）由 Spring AI 包装后重新抛出，
            // 这里还原为友好提示，避免前端看到一长串技术堆栈信息
            log.warn("AI 对话参数提示: {}", e.getMessage());
            return "查询条件好像有点问题：" + e.getMessage();
        } catch (Exception e) {
            log.error("AI 对话调用失败", e);
            throw new BizException("AI 助手暂时不可用，请稍后重试（也可能尚未配置 API 密钥）");
        }
    }

    /**
     * 把前端提交的对话历史转换为 Spring AI 的消息列表
     * <p>
     * 只保留最近 {@link #MAX_HISTORY_MESSAGES} 条；超出单条长度上限的内容会被截断。
     * 系统提示词不在这里添加——它已在 {@code AiConfig} 中设为 ChatClient 的默认系统提示词，
     * 会自动附加到每次请求，无需重复传入。
     *
     * @param request 请求体
     * @return 按时间正序的消息列表
     */
    private List<Message> buildMessages(ChatRequest request) {
        if (request == null || request.getMessages() == null || request.getMessages().isEmpty()) {
            throw new BizException("对话内容不能为空");
        }

        List<ChatMessageDTO> history = request.getMessages();

        // 从最新一条往前截取，再反转回正序（保证最近上下文优先保留）
        int fromIndex = Math.max(0, history.size() - MAX_HISTORY_MESSAGES);
        List<ChatMessageDTO> recent = history.subList(fromIndex, history.size());

        List<Message> messages = new ArrayList<>(recent.size());
        for (ChatMessageDTO item : recent) {
            if (item == null || !StringUtils.hasText(item.getContent())) {
                continue; // 跳过空消息（前端可能残留的空占位）
            }
            String content = truncate(item.getContent().trim());

            // 角色归一化：只有 assistant 视为 AI 回复，其余一律按用户消息处理
            if ("assistant".equalsIgnoreCase(item.getRole())) {
                messages.add(new AssistantMessage(content));
            } else {
                messages.add(new UserMessage(content));
            }
        }

        if (messages.isEmpty()) {
            throw new BizException("对话内容不能为空");
        }
        // 最后一条必须是用户提问，否则模型没有可回答的问题
        Message last = messages.get(messages.size() - 1);
        if (!(last instanceof UserMessage)) {
            throw new BizException("最后一条消息必须是用户的提问");
        }
        return messages;
    }

    /**
     * 截断过长的单条消息，避免上下文被一条超长文本占满
     *
     * @param content 原始内容
     * @return 截断后的内容
     */
    private String truncate(String content) {
        if (content.length() <= MAX_CONTENT_LENGTH) {
            return content;
        }
        return content.substring(0, MAX_CONTENT_LENGTH) + "…（内容过长已截断）";
    }
}
