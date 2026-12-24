package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.dto.ChatRequest;
import com.bikesys.bikemgmtsys.service.AiService;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 助手接口层
 * <p>
 * 与其它 Controller 一致：只做 HTTP 转发，业务逻辑收敛在 {@link AiService}，
 * 校验失败由 Service 抛 BizException，经 GlobalExceptionHandler 统一转 {code, message}。
 */
@RestController
@RequestMapping("/api/ai")
// 解决前端跨域问题（与其它 Controller 保持一致）
@CrossOrigin(origins = "http://localhost:5173")
public class AiController {

    private final AiService aiService;

    public AiController(AiService aiService) {
        this.aiService = aiService;
    }

    /**
     * AI 对话（自然语言查车）
     * POST /api/ai/chat
     * 请求体：{"messages": [{"role": "user", "content": "现在有几辆车？"}, ...]}
     * <p>
     * 需要传入完整对话历史以支持多轮追问；后端无状态，不保存会话。
     *
     * @param request 含对话历史的请求体
     * @return {reply: "AI 的回答文本"}
     */
    @PostMapping("/chat")
    public Map<String, Object> chat(@RequestBody ChatRequest request) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("reply", aiService.chat(request));
        return result;
    }
}
