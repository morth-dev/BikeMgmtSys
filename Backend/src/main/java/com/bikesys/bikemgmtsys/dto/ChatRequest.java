package com.bikesys.bikemgmtsys.dto;

import lombok.Data;

import java.util.List;

/**
 * AI 对话请求体
 * <p>
 * 前端把当前会话的完整历史一次性提交，后端不保存任何会话状态。
 * 非空等校验在 {@code AiService} 内手动完成，与项目其它模块保持一致
 * （本项目统一用 BizException 做校验，未引入 jakarta.validation）。
 */
@Data
public class ChatRequest {

    /** 完整对话历史（按时间正序，最后一条必须是用户的最新提问） */
    private List<ChatMessageDTO> messages;
}
