package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.BikeDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.StatusCountVO;
import com.bikesys.bikemgmtsys.dto.TypeCountVO;
import com.bikesys.bikemgmtsys.entity.BikeType;
import com.bikesys.bikemgmtsys.exception.BizException;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.StringJoiner;

/**
 * AI 助手可调用的「查车工具集」（只读）
 * <p>
 * 大模型本身不知道系统里有哪些车辆，它只能通过这里暴露的方法去查真实数据，
 * 再把查询结果组织成自然语言回答用户。因此本类的作用是：
 * <b>把 {@link BikeService} / {@link BikeTypeService} 的查询能力，翻译成大模型能调用的工具</b>。
 * <p>
 * 设计要点：
 * <ol>
 *   <li><b>只读</b>：只暴露查询方法，不含任何新增/修改/删除，
 *       从根上杜绝模型误操作改坏数据库。</li>
 *   <li><b>返回 String 而非对象</b>：Spring AI 默认用 Jackson 把返回值序列化成 JSON。
 *       本项目主序列化器是 Jackson 3（tools.jackson），而工具链路上还并存 Jackson 2，
 *       直接返回对象有版本不一致的风险；返回已经排版好的中文文本，
 *       既避开该问题，模型理解起来也更直接。</li>
 *   <li><b>参数容错</b>：用户会说「有几辆可租的车」「山地车还有几辆」，
 *       模型提取出的可能是数字 0，也可能是「可租」这样的词，
 *       因此状态与类型名都在这里做一次归一化解析，降低模型填错参数导致查不到的概率。</li>
 *   <li><b>控制返回体量</b>：列表查询限制条数，避免一次把几百辆车塞进上下文导致 token 爆炸。</li>
 * </ol>
 */
@Component
public class AiTools {

    /** 单次列表查询返回的最大条数（防止上下文过大、token 消耗失控） */
    private static final int MAX_LIST_SIZE = 20;

    /** 单次列表查询的默认条数 */
    private static final int DEFAULT_LIST_SIZE = 10;

    private final BikeService bikeService;
    private final BikeTypeService bikeTypeService;

    public AiTools(BikeService bikeService, BikeTypeService bikeTypeService) {
        this.bikeService = bikeService;
        this.bikeTypeService = bikeTypeService;
    }

    // ==================================================================
    // 工具一：总体概况
    // ==================================================================

    /**
     * 查询车辆总体概况：车辆总数 + 各状态数量分布
     * 用户问「一共多少辆车」「现在车辆情况怎么样」时调用。
     *
     * @return 排版好的中文概况文本
     */
    @Tool(name = "getBikeOverview", description = """
            查询车辆总体情况：车辆总数，以及「空闲可租 / 已租出 / 维修中 / 已报废」四种状态各有几辆。
            当用户询问车辆总数、车辆整体情况、状态分布时使用本工具，无需提供任何参数。""")
    public String getBikeOverview() {
        long total = bikeService.countAll();
        List<StatusCountVO> items = bikeService.countByStatusGroup();

        StringBuilder sb = new StringBuilder();
        sb.append("车辆总数：").append(total).append(" 辆\n");
        sb.append("各状态分布：\n");
        for (StatusCountVO item : items) {
            sb.append("- ").append(item.getStatusName()).append("：")
                    .append(item.getTotal()).append(" 辆\n");
        }
        return sb.toString().trim();
    }

    // ==================================================================
    // 工具二：多条件查询车辆列表
    // ==================================================================

    /**
     * 按条件查询车辆列表（编号 / 类型 / 状态 / 品牌 可任意组合）
     *
     * @param bikeNo   车辆编号关键词（模糊匹配），可为 null
     * @param typeName 车辆类型名称（如「山地车」），可为 null
     * @param status   车辆状态，接受「0/1/2/3」或「空闲可租/已租出/维修中/已报废」等说法，可为 null
     * @param brand    品牌关键词（模糊匹配），可为 null
     * @param page     页码，从 1 开始，可为 null（默认 1）
     * @param size     每页条数，可为 null（默认 10，最大 20）
     * @return 排版好的中文列表文本；无匹配时返回明确的「没有查到」提示
     */
    @Tool(name = "listBikes", description = """
            按条件查询车辆列表，支持车辆编号、车辆类型、车辆状态、品牌四个条件任意组合（不传则不过滤）。
            用户问「有哪些车」「山地车还有几辆」「张三品牌的车」「编号 B2024 开头的车」「已租出的车有哪些」时使用。

            参数说明：
            - bikeNo：车辆编号关键词，模糊匹配，如 "B2024"
            - typeName：车辆类型名称，如 "山地车"、"公路车"，没有对应类型时会提示
            - status：车辆状态，可传 0/1/2/3，也可直接传中文：
              0=空闲可租（可租、空闲、可用），1=已租出（租出、已借出），2=维修中（维修、修理），3=已报废（报废）
            - brand：品牌关键词，模糊匹配
            - page：页码，从 1 开始，默认 1
            - size：每页返回条数，默认 10，最多 20

            注意：统计「某状态有几辆」请优先用 getBikeOverview 或 getBikeTypeStats；本工具用于列出具体车辆。""")
    public String listBikes(
            @ToolParam(description = "车辆编号关键词，模糊匹配，如 B2024。不传表示不限", required = false) String bikeNo,
            @ToolParam(description = "车辆类型名称，如 山地车、公路车。不传表示不限", required = false) String typeName,
            @ToolParam(description = "车辆状态：0空闲可租 / 1已租出 / 2维修中 / 3已报废，也可传中文如 可租、维修中。不传表示不限", required = false) String status,
            @ToolParam(description = "品牌关键词，模糊匹配。不传表示不限", required = false) String brand,
            @ToolParam(description = "页码，从 1 开始。不传默认 1", required = false) Integer page,
            @ToolParam(description = "每页条数，默认 10，最大 20", required = false) Integer size) {

        Integer statusCode = parseStatus(status);
        Long typeId = resolveTypeId(typeName);

        int pageNo = (page == null || page < 1) ? 1 : page;
        int pageSize = (size == null || size < 1) ? DEFAULT_LIST_SIZE : Math.min(size, MAX_LIST_SIZE);

        PageResult<BikeDTO> result = bikeService.pageBikes(pageNo, pageSize, bikeNo, typeId, statusCode, brand);

        // 条件描述，便于模型向用户说明「按什么条件查的」
        String condition = describeConditions(bikeNo, typeName, statusCode, brand);

        if (result.getTotal() == 0) {
            return "没有查到符合条件的车辆" + (condition.isEmpty() ? "" : "（查询条件：" + condition + "）") + "。";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("共查到 ").append(result.getTotal()).append(" 辆车");
        if (!condition.isEmpty()) {
            sb.append("（查询条件：").append(condition).append("）");
        }
        sb.append("，当前显示第 ").append(result.getPage()).append("/").append(result.getPages())
                .append(" 页，本页 ").append(result.getList().size()).append(" 条：\n");

        for (BikeDTO bike : result.getList()) {
            sb.append("- 编号 ").append(nullToDash(bike.getBikeNo()))
                    .append("｜类型 ").append(nullToDash(bike.getTypeName()))
                    .append("｜品牌 ").append(nullToDash(bike.getBrand()))
                    .append("｜状态 ").append(statusName(bike.getStatus()))
                    .append("｜位置 ").append(nullToDash(bike.getLocation()))
                    .append("\n");
        }

        if (result.getTotal() > result.getList().size()) {
            sb.append("（还有更多数据，如需查看可指定页码或缩小查询条件）");
        }
        return sb.toString().trim();
    }

    // ==================================================================
    // 工具三：单车详情
    // ==================================================================

    /**
     * 按车辆编号查询单辆车详情
     *
     * @param bikeNo 车辆编号（精确或模糊均可，命中唯一一辆时返回详情）
     * @return 排版好的中文详情文本
     */
    @Tool(name = "getBikeDetail", description = """
            根据车辆编号查询某一辆车的详细信息（类型、品牌、状态、存放位置、购买日期、备注等）。
            当用户询问「B20240001 这辆车的情况」「编号 X 的车在哪」时使用。
            参数 bikeNo 为车辆编号，支持模糊匹配；若匹配到多辆会一并列出，命中唯一一辆时返回完整详情。""")
    public String getBikeDetail(
            @ToolParam(description = "车辆编号，如 B20240001，支持模糊匹配") String bikeNo) {

        if (!StringUtils.hasText(bikeNo)) {
            throw new BizException("请提供要查询的车辆编号");
        }

        PageResult<BikeDTO> result = bikeService.pageBikes(1, 10, bikeNo.trim(), null, null, null);

        if (result.getTotal() == 0) {
            return "没有查到编号包含「" + bikeNo.trim() + "」的车辆，请确认编号是否正确。";
        }
        if (result.getTotal() > 1) {
            // 多辆命中：列出候选，让模型提示用户补充编号
            StringBuilder sb = new StringBuilder();
            sb.append("编号包含「").append(bikeNo.trim()).append("」的车辆有 ")
                    .append(result.getTotal()).append(" 辆，请确认具体是哪一辆：\n");
            for (BikeDTO bike : result.getList()) {
                sb.append("- ").append(bike.getBikeNo())
                        .append("（").append(nullToDash(bike.getTypeName()))
                        .append("｜").append(statusName(bike.getStatus())).append("）\n");
            }
            return sb.toString().trim();
        }

        BikeDTO bike = result.getList().get(0);
        return new StringJoiner("\n")
                .add("车辆编号：" + nullToDash(bike.getBikeNo()))
                .add("车辆类型：" + nullToDash(bike.getTypeName()))
                .add("品牌：" + nullToDash(bike.getBrand()))
                .add("当前状态：" + statusName(bike.getStatus()))
                .add("存放位置：" + nullToDash(bike.getLocation()))
                .add("购买日期：" + (bike.getPurchaseDate() == null ? "—" : bike.getPurchaseDate().toString()))
                .add("备注：" + nullToDash(bike.getRemark()))
                .toString();
    }

    // ==================================================================
    // 工具四：按类型统计
    // ==================================================================

    /**
     * 按车辆类型统计车辆数量
     * 用户问「各种类型各有几辆」「哪种车最多」时调用。
     *
     * @return 排版好的中文统计文本（无车的类型也会列出，便于说明哪些类型还没挂车）
     */
    @Tool(name = "getBikeTypeStats", description = """
            按车辆类型统计各有多少辆车，包含目前没有任何车辆的类型（数量为 0）。
            当用户询问「每种类型各有多少辆」「哪个类型的车最多」「有哪些车辆类型」时使用本工具，无需提供任何参数。""")
    public String getBikeTypeStats() {
        List<TypeCountVO> items = bikeTypeService.countGroupByType();

        if (items.isEmpty()) {
            return "系统里还没有配置任何车辆类型。";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("按类型统计车辆数量：\n");
        long sum = 0;
        for (TypeCountVO item : items) {
            sb.append("- ").append(item.getTypeName()).append("：")
                    .append(item.getTotal()).append(" 辆\n");
            sum += item.getTotal();
        }
        sb.append("合计：").append(sum).append(" 辆");
        return sb.toString().trim();
    }

    // ==================================================================
    // 私有辅助：参数归一化与文本格式化
    // ==================================================================

    /**
     * 把模型给出的状态参数归一化为 0/1/2/3
     * <p>
     * 模型可能传数字（"0"）也可能传中文（"可租"、"维修中"），这里统一容错解析。
     * 传 null / 空串表示「不按状态过滤」，返回 null；
     * 完全无法识别时抛业务异常，让模型知道参数错了并自行修正后重试。
     *
     * @param raw 模型给出的原始状态参数
     * @return 状态码 0~3；未提供时返回 null
     */
    private Integer parseStatus(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String text = raw.trim();

        // ① 优先按数字解析
        try {
            int code = Integer.parseInt(text);
            if (code >= 0 && code <= 3) {
                return code;
            }
            throw new BizException("车辆状态只能是 0空闲可租 / 1已租出 / 2维修中 / 3已报废");
        } catch (NumberFormatException ignored) {
            // 不是数字，继续按中文关键词解析
        }

        // ② 按中文关键词解析（注意「已报废」需先于「维修」判断的顺序无关，四种互不包含）
        if (text.contains("报废") || text.contains("废弃")) {
            return 3;
        }
        if (text.contains("维修") || text.contains("修理") || text.contains("维护")) {
            return 2;
        }
        if (text.contains("租出") || text.contains("租借") || text.contains("借出")) {
            return 1;
        }
        if (text.contains("可租") || text.contains("空闲") || text.contains("可用") || text.contains("在库")) {
            return 0;
        }

        throw new BizException("无法识别的车辆状态「" + raw
                + "」，可用状态为：空闲可租 / 已租出 / 维修中 / 已报废");
    }

    /**
     * 把模型给出的类型名称解析为真实存在的 typeId
     * <p>
     * 用户通常只说类型名（"山地车"）而不知道 id，模型也拿不到 id，
     * 因此这里按名称解析。优先精确匹配，其次包含匹配（"山地" → "山地车"）。
     * 找不到时抛业务异常，并在提示里列出全部可用类型，便于模型改用正确名称重试。
     *
     * @param typeName 类型名称关键词，可为 null
     * @return 对应的类型ID；未提供时返回 null
     */
    private Long resolveTypeId(String typeName) {
        if (!StringUtils.hasText(typeName)) {
            return null;
        }
        String name = typeName.trim();
        List<BikeType> types = bikeTypeService.listTypes();

        // ① 精确匹配（忽略大小写与空格）
        for (BikeType type : types) {
            if (type.getName() != null && type.getName().equalsIgnoreCase(name)) {
                return type.getId();
            }
        }
        // ② 双向包含匹配：用户说「山地」能命中「山地车」；用户说「山地车类型」也能命中
        for (BikeType type : types) {
            String typeNameInDb = type.getName();
            if (typeNameInDb == null) {
                continue;
            }
            if (typeNameInDb.contains(name) || name.contains(typeNameInDb)) {
                return type.getId();
            }
        }

        String available = types.stream()
                .map(BikeType::getName)
                .filter(StringUtils::hasText)
                .reduce((a, b) -> a + "、" + b)
                .orElse("（暂无任何类型）");
        throw new BizException("没有找到名称包含「" + name + "」的车辆类型。当前系统已有的类型是：" + available);
    }

    /**
     * 把查询条件拼成一句人话，便于模型向用户复述「按什么条件查的」
     *
     * @param bikeNo   编号关键词
     * @param typeName 类型名称
     * @param status   已解析的状态码
     * @param brand    品牌关键词
     * @return 条件描述；无条件时返回空串
     */
    private String describeConditions(String bikeNo, String typeName, Integer status, String brand) {
        StringJoiner joiner = new StringJoiner("、");
        if (StringUtils.hasText(bikeNo)) {
            joiner.add("编号含「" + bikeNo.trim() + "」");
        }
        if (StringUtils.hasText(typeName)) {
            joiner.add("类型为「" + typeName.trim() + "」");
        }
        if (status != null) {
            joiner.add("状态为「" + statusName(status) + "」");
        }
        if (StringUtils.hasText(brand)) {
            joiner.add("品牌含「" + brand.trim() + "」");
        }
        return joiner.toString();
    }

    /**
     * 状态码转中文名（与 BikeService 的字典保持一致）
     *
     * @param status 状态码
     * @return 中文状态名；未知值给出可读提示
     */
    private String statusName(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case 0 -> "空闲可租";
            case 1 -> "已租出";
            case 2 -> "维修中";
            case 3 -> "已报废";
            default -> "未知状态(" + status + ")";
        };
    }

    /**
     * null 或空白字段在文本里显示为「—」，避免模型把 null 当有效信息转述给用户
     *
     * @param value 原始值
     * @return 展示文本
     */
    private String nullToDash(String value) {
        return StringUtils.hasText(value) ? value : "—";
    }
}
