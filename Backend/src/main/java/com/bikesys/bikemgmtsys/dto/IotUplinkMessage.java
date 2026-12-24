package com.bikesys.bikemgmtsys.dto;

import lombok.Data;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;

/**
 * 设备上行报文的解析结果（内部传输对象，不直接返回给前端）
 * <p>
 * 把「JSON → 结构化字段」这一步集中在这里，有两个好处：
 * <ol>
 *   <li>报文契约（字段名、类型、取值）只在一处定义，与
 *       {@code docs/物联网接入方案.md §3.2/§3.3} 一一对应，
 *       改契约时不会漏改某个分支；</li>
 *   <li>解析失败与字段缺失的处理方式统一，避免每个调用点各写一套判空。</li>
 * </ol>
 * <p>
 * <b>设计要点：字段一律可空，不做「缺失即报错」的强校验</b>。
 * 设备固件版本各不相同，新旧设备可能少报某个字段（例如早期的模块没有 GPS）。
 * 苛求字段齐全会让一台只会少报字段的设备完全无法接入；
 * 正确的做法是「收到什么记什么」，缺失的留 NULL，
 * 由业务层按「NULL = 未知」处理。唯一必填的是身份与序号相关字段
 * （deviceNo / bootId / seq），因为没有它们就无法定位设备、也无法去重。
 */
@Data
public class IotUplinkMessage {

    /** 报文类型：遥测 */
    public static final String KIND_TELEMETRY = "telemetry";

    /**
     * 设备编号最大长度（与 device.device_no 列长度一致）
     * <p>
     * <b>为什么必须在解析阶段硬校验长度</b>：幂等锚点用的是
     * {@code INSERT IGNORE}（它会将超长截断、类型错误等一律降级为警告而不报错），
     * 若此处不拦，一个超过列长的 {@code bootId} 会被静默截断后入库，
     * 与真实值不同却仍占据唯一键 —— 等于去重依据被静默篡改。
     */
    private static final int MAX_DEVICE_NO_LENGTH = 64;

    /** 开机会话号最大长度（与 device.last_boot_id / iot_event.boot_id 列长度一致） */
    private static final int MAX_BOOT_ID_LENGTH = 64;

    /** 事件类型最大长度（与 iot_event.event_type 列长度一致） */
    private static final int MAX_EVENT_TYPE_LENGTH = 32;

    /** 报文类型：事件 */
    public static final String KIND_EVENT = "event";

    /** 事件类型：开锁 */
    public static final String EVENT_LOCK_OPENED = "LOCK_OPENED";

    /** 事件类型：关锁 */
    public static final String EVENT_LOCK_CLOSED = "LOCK_CLOSED";

    /** 事件类型：围栏外（防盗告警） */
    public static final String EVENT_GEO_FENCE_OUT = "GEO_FENCE_OUT";

    /**
     * 复用的 JsonMapper
     * <p>
     * 静态单例，避免每解析一条报文都新建一个（IoT 场景下报文量是万级/天）。
     * 用 Jackson 3 的 {@link JsonMapper}（本项目主序列化器为 Jackson 3，
     * 即 {@code tools.jackson} 包，见 {@code AiTools} 中的说明）。
     */
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    /** 报文类型：{@link #KIND_TELEMETRY} 或 {@link #KIND_EVENT} */
    private String kind;

    /** 设备编号（必填，用于定位设备） */
    private String deviceNo;

    /** 设备本次开机的会话号（必填，与 seq 共同构成幂等键） */
    private String bootId;

    /** 设备上报序号（必填，同一次开机内单调递增） */
    private Long seq;

    /** 设备侧毫秒时间戳（仅用于排序展示，绝不参与计费） */
    private Long ts;

    /** 锁状态：0关锁 1开锁，可空 */
    private Integer lock;

    /** 电量百分比 0~100，可空 */
    private Integer battery;

    /** 纬度，可空 */
    private BigDecimal lat;

    /** 经度，可空 */
    private BigDecimal lng;

    /** 速度 km/h，可空 */
    private BigDecimal speed;

    /** 固件版本，可空 */
    private String fw;

    /** 事件类型（仅事件报文有值） */
    private String event;

    /** 事件来源：card 刷卡 / app 扫码 / ble 蓝牙 / auto 自动锁 */
    private String source;

    /**
     * 是否为事件报文
     *
     * @return true=事件，false=遥测
     */
    public boolean isEvent() {
        return KIND_EVENT.equals(kind);
    }

    /**
     * 解析上行报文
     * <p>
     * 报文类型优先由<b>主题后缀</b>判定（{@code .../up/telemetry} 或 {@code .../up/event}），
     * 而不是由负载里有没有 {@code event} 字段来猜 —— 主题是路由依据，比负载结构可靠：
     * 将来若在事件报文里增加同名字段，或遥测报文里出现类似字段，按负载猜就会误判。
     *
     * @param topic   MQTT 主题
     * @param payload 负载字节
     * @return 解析结果
     * @throws IllegalArgumentException 负载不是合法 JSON，或缺少身份/序号必填字段
     */
    public static IotUplinkMessage parse(String topic, byte[] payload) {
        JsonNode root;
        try {
            root = MAPPER.readTree(payload);
        } catch (Exception e) {
            // 坏包重试还是坏包，因此由调用方丢弃并计数，不做重试
            throw new IllegalArgumentException("负载不是合法 JSON：" + e.getMessage(), e);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("负载不是 JSON 对象");
        }

        IotUplinkMessage msg = new IotUplinkMessage();
        msg.kind = resolveKind(topic, root);
        msg.deviceNo = textOrNull(root, "deviceNo");
        msg.bootId = textOrNull(root, "bootId");
        msg.seq = longOrNull(root, "seq");
        msg.ts = longOrNull(root, "ts");
        msg.lock = intOrNull(root, "lock");
        msg.battery = intOrNull(root, "battery");
        msg.lat = decimalOrNull(root, "lat");
        msg.lng = decimalOrNull(root, "lng");
        msg.speed = decimalOrNull(root, "speed");
        msg.fw = textOrNull(root, "fw");
        msg.event = textOrNull(root, "event");
        msg.source = textOrNull(root, "source");

        // 身份与序号是硬性要求：没有 deviceNo 无法定位设备；
        // 没有 bootId/seq 则无法去重（而 QoS1 事件必然重复投递）。
        if (msg.deviceNo == null || msg.deviceNo.isBlank()) {
            throw new IllegalArgumentException("缺少 deviceNo，无法定位设备");
        }
        if (msg.bootId == null || msg.bootId.isBlank()) {
            throw new IllegalArgumentException("缺少 bootId，无法进行幂等判重");
        }
        if (msg.seq == null) {
            throw new IllegalArgumentException("缺少 seq，无法进行幂等判重");
        }
        if (msg.isEvent() && (msg.event == null || msg.event.isBlank())) {
            throw new IllegalArgumentException("事件报文缺少 event 字段");
        }

        // 长度硬校验：见 MAX_DEVICE_NO_LENGTH 的注释（INSERT IGNORE 会静默截断）
        requireLength(msg.deviceNo, MAX_DEVICE_NO_LENGTH, "deviceNo");
        requireLength(msg.bootId, MAX_BOOT_ID_LENGTH, "bootId");
        if (msg.isEvent()) {
            requireLength(msg.event, MAX_EVENT_TYPE_LENGTH, "event");
        }
        return msg;
    }

    /**
     * 校验字段长度不超过列定义
     * <p>
     * 超长会让 {@code INSERT IGNORE} 静默截断（写进库的值与设备上报的不一致，
     * 但唯一键仍被占位），必须提前拦住并丢弃该报文。
     */
    private static void requireLength(String value, int maxLength, String field) {
        if (value != null && value.length() > maxLength) {
            throw new IllegalArgumentException(String.format(
                    "%s 长度 %d 超过上限 %d，已拒绝（避免被静默截断而污染幂等键）",
                    field, value.length(), maxLength));
        }
    }

    /**
     * 判定报文类型
     * 主题后缀优先；主题不含后缀信息时（自定义主题）再回落到负载字段判断。
     */
    private static String resolveKind(String topic, JsonNode root) {
        if (topic != null) {
            if (topic.endsWith("/telemetry")) {
                return KIND_TELEMETRY;
            }
            if (topic.endsWith("/event")) {
                return KIND_EVENT;
            }
        }
        return root.hasNonNull("event") ? KIND_EVENT : KIND_TELEMETRY;
    }

    private static String textOrNull(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        return node.asString();
    }

    private static Long longOrNull(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull() || !node.isNumber()) {
            return null;
        }
        return node.asLong();
    }

    private static Integer intOrNull(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull() || !node.isNumber()) {
            return null;
        }
        return node.asInt();
    }

    /**
     * 读取小数字段
     * <p>
     * 用 {@code BigDecimal.valueOf(double)} 而不是 {@code new BigDecimal(double)}：
     * 后者会把二进制的浮点误差完整暴露出来（如 31.2304 变成
     * 31.2303999999999993076...），远超数据库 DECIMAL(10,7) 的精度；
     * {@code valueOf} 用的是 {@code Double.toString} 的规范表示，结果符合直觉。
     */
    private static BigDecimal decimalOrNull(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull() || !node.isNumber()) {
            return null;
        }
        return BigDecimal.valueOf(node.asDouble());
    }
}
