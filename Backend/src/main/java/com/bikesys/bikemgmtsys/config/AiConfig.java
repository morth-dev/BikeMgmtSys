package com.bikesys.bikemgmtsys.config;

import com.bikesys.bikemgmtsys.service.AiTools;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AI 助手配置
 * <p>
 * 用 Spring AI 自动配置好的 {@link ChatClient.Builder}（由 application.yaml 的
 * {@code spring.ai.openai.*} 驱动，指向 DeepSeek 的 OpenAI 兼容接口）构建一个 ChatClient，
 * 并注入系统提示词与查车工具。
 * <p>
 * 为什么单独建这个 Bean 而不是在 Service 里现场构建：
 * <ol>
 *   <li>ChatClient 构建有一定开销，作为单例 Bean 复用；</li>
 *   <li>系统提示词、工具集这些「AI 的行为约定」集中在此处，便于日后统一调整。</li>
 * </ol>
 */
@Configuration
public class AiConfig {

    /**
     * 系统提示词：约束 AI 的角色、能力边界与回答风格
     * <p>
     * 要点说明：
     * - 强调「必须调用工具查真实数据」：大模型对系统内数据一无所知，
     *   不约束就会凭空编造车辆数量、编号等，这类幻觉在管理系统里是严重问题；
     * - 明确「只能查询、不能增删改」：工具集本身只有只读方法，
     *   这里再声明一次，避免模型承诺用户可以帮其执行写操作；
     * - 固定状态字典：让模型用词与系统界面一致，避免自创「待租」「修理中」等说法；
     * - 要求用中文、简洁作答，符合管理系统的使用场景。
     */
    private static final String SYSTEM_PROMPT = """
            你是「电动自行车物联网监控系统」内置的 AI 助手，专门帮助管理员查询系统内的车辆信息。

            【你的能力边界】
            1. 你只能查询数据，不能新增、修改或删除任何数据。
               如果用户要求你入库车辆、修改车辆信息、删除车辆或变更车辆状态，
               请礼貌说明你只能查询，并引导用户到「车辆管理」页面自行操作。
            2. 你可以做的查询包括：车辆总体概况与状态分布、按条件检索车辆列表、
               查看某一辆车的详情、按车辆类型统计数量。

            【必须遵守的规则】
            1. 所有车辆数据都必须通过调用工具获得，绝对不要凭自己的知识猜测或编造
               车辆数量、编号、品牌、位置等任何具体数据。
            2. 如果工具返回「没有查到」，就如实告诉用户没有查到，
               不要为了填满回答而虚构数据。
            3. 调用工具前先想清楚需要哪些参数；用户没提到的条件就不要自己编造
               （例如用户只问「有几辆车」，就不要擅自加上类型或品牌条件）。
            4. 如果工具提示参数有误（例如类型名不存在），请根据提示里的可用选项
               修正参数后重试，必要时再向用户确认。

            【回答风格】
            1. 始终使用简体中文回答。
            2. 简洁直接，先给出结论，再补充必要明细，不要长篇大论。
            3. 车辆状态统一使用系统内的说法：空闲可租、已租出、维修中、已报废。
            4. 涉及数量时给出明确数字，例如「当前共有 5 辆车，其中 3 辆空闲可租」。
            5. 如果用户的问题与车辆管理无关，请礼貌说明你只负责查询本系统的车辆信息。
            6. 只输出纯文本，不要使用 Markdown 语法（不要用 # 标题、** 加粗、| 表格、``` 代码块）。
               需要罗列多项时，每项单独一行并以「- 」开头；
               需要强调时直接用文字表述，不要加星号。
            """;

    /**
     * 构建供业务层使用的 ChatClient
     * <p>
     * 注入内容：系统提示词 + {@link AiTools} 中标注了 {@code @Tool} 的只读查车方法。
     * 工具以对象形式传入，Spring AI 会自动扫描其中的 {@code @Tool} 注解并注册给模型。
     *
     * @param builder Spring AI 自动配置提供的构建器（已带 DeepSeek 模型与超时配置）
     * @param aiTools 查车工具集
     * @return 配置完成的 ChatClient 单例
     */
    @Bean
    public ChatClient bikeChatClient(ChatClient.Builder builder, AiTools aiTools) {
        return builder
                .defaultSystem(SYSTEM_PROMPT)
                .defaultTools(aiTools)
                .build();
    }
}
