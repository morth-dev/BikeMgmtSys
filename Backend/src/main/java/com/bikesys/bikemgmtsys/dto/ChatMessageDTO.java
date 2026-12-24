package com.bikesys.bikemgmtsys.dto;

import lombok.Data;

/**
 * AI 对话单条消息（请求 / 响应共用）
 * <p>
 * 多轮上下文由前端维护：前端把完整对话数组发给后端，后端每次都是无状态的一次调用，
 * 因此这个类既是请求体里的一个元素，也是响应体里的一个元素。
 */
@Data
public class ChatMessageDTO {

    /** 角色：user=用户提问，assistant=AI 回复 */
    private String role;

    /** 消息文本内容 */
    private String content;
}
