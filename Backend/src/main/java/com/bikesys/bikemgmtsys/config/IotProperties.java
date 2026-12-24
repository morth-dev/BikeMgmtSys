package com.bikesys.bikemgmtsys.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 物联网 MQTT 连接配置
 * <p>
 * 对应 application.yaml / application-local.yaml 中的 {@code iot.mqtt.*}。
 * <p>
 * <b>为什么连接参数放配置文件，而不放 system_config 表</b>（见方案 §6.4）：
 * <ol>
 *   <li>建立连接发生在应用启动阶段，<b>早于</b> {@code SystemConfigService} 可用
 *       （配置服务本身依赖数据库与 Hibernate 初始化完成）；</li>
 *   <li>MQTT 密码是设备凭证，不应以明文存进业务数据库 ——
 *       数据库一旦泄露，攻击者可直接伪造任意车辆的上报。</li>
 * </ol>
 * 而「总开关 / 离线阈值 / 是否自动归还」这类<b>业务开关</b>才放 system_config，
 * 因为它们需要在运行期随时调整，且不含敏感信息。
 * <p>
 * <b>默认值刻意全部为「不启用」</b>：不配置 {@code iot.mqtt.*} 时
 * {@code enabled=false}，应用照常启动、完全不影响现有功能，
 * 真正做到「不接设备也能跑」。
 */
@Component
@ConfigurationProperties(prefix = "iot")
public class IotProperties {

    /** MQTT 连接相关配置 */
    private Mqtt mqtt = new Mqtt();

    public Mqtt getMqtt() {
        return mqtt;
    }

    public void setMqtt(Mqtt mqtt) {
        this.mqtt = mqtt;
    }

    /**
     * MQTT 连接参数
     */
    public static class Mqtt {

        /**
         * 是否启用 MQTT 接入
         * <p>
         * 默认 false。未显式开启时，应用启动会跳过整个连接流程并打印一条提示 ——
         * 这是「不接设备也能跑」的保证。
         */
        private boolean enabled = false;

        /**
         * Broker 地址，须带协议前缀
         * <p>
         * EMQX Cloud Serverless 只开放 TLS 端口，因此形如
         * {@code ssl://xxxx.iot.emqxcloud.cn:8883}。
         * 本机调试桩 broker 时可用 {@code ssl://localhost:8883}。
         */
        private String broker;

        /**
         * 客户端ID
         * <p>
         * <b>必须固定</b>，不能每次启动随机生成：配合 {@code cleanSession=false}，
         * 固定的客户端ID才能让 broker 认出「这是刚才那个会话」，
         * 从而在短暂断线重连的间隙把离线期间的消息补发过来，避免漏处理事件。
         * <p>
         * ⚠️ 同一时刻只能有一个实例使用该ID：MQTT 规定重复的客户端ID会导致
         * 先连接者被踢下线。因此多实例部署时<b>每个实例必须用不同的ID</b>
         * （如 bikesys-backend-01 / -02），并且订阅必须改为共享订阅
         * {@code $share/bikesys/bike/+/up/#}，否则每个实例都会收到同一份消息。
         */
        private String clientId = "bikesys-backend";

        /** MQTT 用户名（EMQX「访问控制 → 客户端认证」中配置） */
        private String username;

        /** MQTT 密码 */
        private String password;

        /**
         * CA 证书位置，支持 {@code classpath:certs/emqx-ca.crt} 或文件绝对路径
         * <p>
         * 从 EMQX 部署概览页下载。为空时回落到 JVM 默认信任库 ——
         * 对公有云的自签 CA 通常会校验失败，因此生产环境必须配置。
         */
        private String caCert;

        /**
         * 是否跳过证书校验
         * <p>
         * <b>⚠️ 仅供本机自签证书调试</b>。开启后连接仍加密，但不再验证对端身份，
         * 无法防御中间人攻击。生产环境必须保持 false（启用时会打印醒目警告）。
         */
        private boolean insecure = false;

        /**
         * 是否使用干净会话
         * <p>
         * 默认 <b>false</b>（保留会话）：断线重连期间 broker 会缓存 QoS1 消息，
         * 避免漏掉事件。
         * <p>
         * 代价：EMQX 的计费口径包含「断线后会话仍在保留期内的客户端」，
         * 会话保留期越长越耗免费额度。本项目的量级下这点消耗可忽略，
         * 但需知悉该权衡（见方案 §7.5）。
         */
        private boolean cleanSession = false;

        /** 心跳间隔（秒）：broker 在该时长的 1.5 倍内收不到心跳即判定掉线 */
        private int keepAliveSeconds = 60;

        /** 连接超时（秒） */
        private int connectionTimeoutSeconds = 15;

        /** 是否自动重连：断线后由 paho 自行重连，无需自行实现重试循环 */
        private boolean automaticReconnect = true;

        /**
         * 持久化目录（存放尚未确认的 QoS1 消息）
         * <p>
         * <b>为什么必须显式指定</b>：paho 的默认行为是把持久化目录建在
         * <b>进程工作目录</b>下（形如 {@code Backend/bikesys-backend-01-ssl...}），
         * 这会造成两个实际问题：
         * <ol>
         *   <li>污染项目目录 / 部署目录，且目录名随客户端ID与 broker 地址变化，
         *       越积越多（因为每次改配置就多一个）；</li>
         *   <li>若工作目录只读（容器化部署的常见情况），连接直接失败。</li>
         * </ol>
         * 留空时回落到系统临时目录下的固定子目录，既不污染项目，
         * 也保证可写。需要跨重启保留未确认消息时，可改为持久化磁盘路径。
         */
        private String persistenceDir;

        /**
         * 订阅主题过滤列表
         * <p>
         * 默认 {@code bike/+/up/#} 覆盖全部设备的遥测与事件。
         * 多实例部署时此处应改为共享订阅 {@code $share/bikesys/bike/+/up/#}。
         */
        private List<String> subscribeTopics = new ArrayList<>(List.of("bike/+/up/#"));

        /**
         * 遥测主题的订阅 QoS
         * <p>
         * 0 = 最多一次。遥测是高频、允许丢失的数据，用 QoS0 最省流量。
         * 订阅端的 QoS 取「发布 QoS 与订阅 QoS 的较小值」，因此这里设 0
         * 意味着遥测消息不会被重传。
         */
        private int qosTelemetry = 0;

        /**
         * 事件主题的订阅 QoS
         * <p>
         * 1 = 至少一次。<b>必然产生重复投递</b>，这正是必须实现幂等锚点的原因
         * （见 {@code IotEventRepository.tryClaimEvent}）。
         */
        private int qosEvent = 1;

        // ---------------- getter / setter ----------------

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getBroker() {
            return broker;
        }

        public void setBroker(String broker) {
            this.broker = broker;
        }

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getCaCert() {
            return caCert;
        }

        public void setCaCert(String caCert) {
            this.caCert = caCert;
        }

        public boolean isInsecure() {
            return insecure;
        }

        public void setInsecure(boolean insecure) {
            this.insecure = insecure;
        }

        public boolean isCleanSession() {
            return cleanSession;
        }

        public void setCleanSession(boolean cleanSession) {
            this.cleanSession = cleanSession;
        }

        public int getKeepAliveSeconds() {
            return keepAliveSeconds;
        }

        public void setKeepAliveSeconds(int keepAliveSeconds) {
            this.keepAliveSeconds = keepAliveSeconds;
        }

        public int getConnectionTimeoutSeconds() {
            return connectionTimeoutSeconds;
        }

        public void setConnectionTimeoutSeconds(int connectionTimeoutSeconds) {
            this.connectionTimeoutSeconds = connectionTimeoutSeconds;
        }

        public boolean isAutomaticReconnect() {
            return automaticReconnect;
        }

        public void setAutomaticReconnect(boolean automaticReconnect) {
            this.automaticReconnect = automaticReconnect;
        }

        public String getPersistenceDir() {
            return persistenceDir;
        }

        public void setPersistenceDir(String persistenceDir) {
            this.persistenceDir = persistenceDir;
        }

        public List<String> getSubscribeTopics() {
            return subscribeTopics;
        }

        public void setSubscribeTopics(List<String> subscribeTopics) {
            this.subscribeTopics = subscribeTopics;
        }

        public int getQosTelemetry() {
            return qosTelemetry;
        }

        public void setQosTelemetry(int qosTelemetry) {
            this.qosTelemetry = qosTelemetry;
        }

        public int getQosEvent() {
            return qosEvent;
        }

        public void setQosEvent(int qosEvent) {
            this.qosEvent = qosEvent;
        }

        /**
         * 校验已启用的配置是否完整
         * <p>
         * 只检查「开了就必须有」的项，避免启动时报出难以定位的空指针。
         *
         * @return 校验错误说明；配置完整时返回 null
         */
        public String validate() {
            if (!enabled) {
                return null;
            }
            if (broker == null || broker.isBlank()) {
                return "iot.mqtt.enabled=true 但未配置 iot.mqtt.broker";
            }
            if (clientId == null || clientId.isBlank()) {
                return "iot.mqtt.client-id 不能为空（固定客户端ID是断线续传的前提）";
            }
            if (subscribeTopics == null || subscribeTopics.isEmpty()) {
                return "iot.mqtt.subscribe-topics 不能为空，否则收不到任何上报";
            }
            return null;
        }
    }
}
