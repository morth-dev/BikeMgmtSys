package com.bikesys.bikemgmtsys.config;

import com.bikesys.bikemgmtsys.service.IotIngestService;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MqttDefaultFilePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;

import java.io.File;
import java.util.Deque;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * MQTT 接入通道配置（物联网上行数据入口）
 * <p>
 * 设计说明见 {@code docs/物联网接入方案.md §6.2}。
 * <p>
 * <b>为什么后端「主动连出去」而不是等云平台回调（webhook）</b>：
 * 本后端运行在 {@code localhost:8080}，没有公网入口。webhook 要求被调用方
 * 公网可达（需要公网 IP 或 frp/ngrok 之类的内网穿透）；而 MQTT 客户端
 * 是<b>出站连接</b>，可以工作在 NAT 之后，无需任何端口映射。
 * <p>
 * <b>⭐ 最重要的设计约束：MQTT 连不上绝不能导致应用启动失败。</b>
 * 租借、维修、统计等核心功能与物联网无关，若因为 broker 不可达（网络抖动、
 * 凭证过期、EMQX 欠费停机）就整个后端起不来，等于把可选功能的故障升级成
 * 全站故障。因此：
 * <ul>
 *   <li>{@code iot.mqtt.enabled=false}（默认）时完全不创建连接；</li>
 *   <li>即使 enabled=true，连接过程中的任何异常都只记录日志、不向外抛；</li>
 *   <li>连接失败后由 paho 的自动重连持续尝试，期间应用照常提供服务。</li>
 * </ul>
 */
@Configuration
public class MqttConfig {

    private static final Logger log = LoggerFactory.getLogger(MqttConfig.class);

    /** 与 broker 断线时 paho 的重连行为由 automaticReconnect 负责，此处无需自实现 */
    private final IotProperties iotProperties;
    private final IotIngestService iotIngestService;

    /** MQTT 客户端（未启用时为 null） */
    private volatile MqttClient client;

    /** 是否已成功建立过连接（供管理端展示接入通道状态） */
    private final AtomicBoolean connected = new AtomicBoolean(false);

    /** 最近一次连接失败的原因（供管理端展示，避免只能翻日志） */
    private volatile String lastError;

    // ==================================================================
    // 重复 client-id 互踢检测
    // ==================================================================
    //
    // 【为什么需要专门检测这个】
    // MQTT 规定：同一 broker 上，新的同 client-id 连接会【踢掉】已有连接。
    // 于是两个用同一 client-id 的实例会互相踢：A 连上踢掉 B → B 自动重连踢掉 A
    // → A 自动重连踢掉 B …… 无限循环。
    // 其签名非常特殊：**连接是成功的（CONNACK 正常），但几秒内就被断开，反复发生**。
    //
    // 2026-09-26 在真实 EMQX 上实测到该故障：IDE 实例与本机实例共用
    // bikesys-backend-01，57.7 秒内重连 40 次（平均间隔 1.48 秒）。
    //
    // 【为什么必须告警而不是静默重连】
    // EMQX Serverless 按【连接分钟】计费，且不足一分钟向上取整。
    // 稳定会话下 6 个连接 24×7 只占免费额度约 26%；
    // 但 1.48 秒一次的重连等于每分钟约 41 个连接分钟，
    // 单月约 175 万分钟，超过 100 万免费额度，约 17 天就会耗尽 ——
    // 而表面症状只是「设备数据收不到」，极易被当成设备故障去排查。

    /** 成功建立连接的时间戳（滑动窗口，用于识别互踢） */
    private final Deque<Long> successfulConnects = new ConcurrentLinkedDeque<>();

    /** 互踢判定窗口（秒） */
    private static final int CHURN_WINDOW_SECONDS = 60;

    /** 窗口内成功连接达到该次数即判定为疑似互踢 */
    private static final int CHURN_THRESHOLD = 4;

    /** 同一故障的告警最小间隔（秒），避免每 1.5 秒刷一行日志 */
    private static final long CHURN_WARN_INTERVAL_SECONDS = 300;

    /** 上次输出互踢告警的时间（0=从未） */
    private volatile long lastChurnWarnAt;

    /**
     * 报文处理线程池
     * <p>
     * <b>为什么必须是单线程</b>：
     * <ol>
     *   <li><b>保证顺序</b>：新鲜度判断依赖「水位线只增不减」。
     *       若两条报文被并发处理，先到的旧包可能后完成，把水位线拉低，
     *       导致后续正常报文被误判为陈旧而丢弃。单线程 FIFO 从结构上杜绝此问题。</li>
     *   <li><b>不阻塞回调线程</b>：paho 的 {@code messageArrived} 在网络线程上回调，
     *       在其中执行数据库事务会阻塞心跳响应与 ACK 发送，
     *       严重时 paho 会因超时判定连接已死。交接到独立线程后回调立即返回。</li>
     * </ol>
     * 吞吐量对 5 台车（约 1 条/30 秒）绰绰有余。
     * <b>若将来设备数大幅增长需要并行</b>：正确做法是<b>按 deviceNo 分片</b>到 N 个线程
     * （保证同一设备的报文始终落在同一线程以维持顺序），而不是换成无界的公共线程池。
     */
    private ExecutorService ingestExecutor;

    public MqttConfig(IotProperties iotProperties, IotIngestService iotIngestService) {
        this.iotProperties = iotProperties;
        this.iotIngestService = iotIngestService;
    }

    /**
     * 应用就绪后建立 MQTT 连接
     * <p>
     * 用 {@link ApplicationReadyEvent} 而不是 {@code @PostConstruct}：
     * 这个时机所有 Bean（包括 JPA、SystemConfigService）都已初始化完成，
     * 可以安全地开始接收并处理报文。若在 {@code @PostConstruct} 阶段就连接，
     * 消息可能在依赖尚未就绪时到达，处理时会出现难以定位的空指针或事务异常。
     * <p>
     * <b>无论连接成功与否，本方法都不会抛出异常</b>（见类注释的约束说明）。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        IotProperties.Mqtt mqtt = iotProperties.getMqtt();

        if (!mqtt.isEnabled()) {
            log.info("物联网 MQTT 接入未启用（iot.mqtt.enabled=false），"
                    + "系统将以纯人工模式运行；如需接入设备请配置 iot.mqtt.* 后重启");
            return;
        }

        String configError = mqtt.validate();
        if (configError != null) {
            // 显式启用了却配置不全：这是配置错误，必须醒目地告诉用户，
            // 但依然不能让应用起不来 —— 核心业务与物联网无关。
            lastError = configError;
            log.error("物联网 MQTT 配置不完整，接入通道未启动：{}。"
                    + "核心功能不受影响，配置修正后重启即可。", configError);
            return;
        }

        ingestExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "iot-ingest");
            // 设为非守护线程会被 JVM 等待，导致停机变慢；设为守护线程随 JVM 一起退出
            thread.setDaemon(true);
            return thread;
        });

        try {
            connect(mqtt);
        } catch (Exception e) {
            // 关键：捕获全部异常。broker 不可达、凭证错误、证书校验失败等
            // 都只影响物联网功能，绝不能让整个应用启动失败。
            lastError = e.getMessage();
            log.error("物联网 MQTT 连接失败，接入通道未建立：{}。"
                    + "核心功能不受影响；请检查 broker 地址/凭证/CA 证书，"
                    + "修正后重启应用（或等待自动重连）。", e.getMessage());
            log.debug("MQTT 连接失败详情", e);
        }
    }

    /**
     * 建立连接、注册回调、订阅主题
     */
    private void connect(IotProperties.Mqtt mqtt) throws Exception {
        // 固定的客户端ID：配合 cleanSession=false 才能在短暂断线期间
        // 让 broker 认出同一会话并补发离线消息。
        //
        // 必须显式传入持久化目录：paho 默认会把它建在【进程工作目录】下
        // （形如 Backend/bikesys-backend-01-ssl...），既污染项目/部署目录，
        // 又会在工作目录只读（容器化部署常见）时直接导致连接失败。
        File persistenceDir = resolvePersistenceDir(mqtt);
        client = new MqttClient(mqtt.getBroker(), mqtt.getClientId(),
                new MqttDefaultFilePersistence(persistenceDir.getAbsolutePath()));

        MqttConnectOptions options = new MqttConnectOptions();
        options.setCleanSession(mqtt.isCleanSession());
        options.setAutomaticReconnect(mqtt.isAutomaticReconnect());
        options.setConnectionTimeout(mqtt.getConnectionTimeoutSeconds());
        options.setKeepAliveInterval(mqtt.getKeepAliveSeconds());
        if (mqtt.getUsername() != null && !mqtt.getUsername().isBlank()) {
            options.setUserName(mqtt.getUsername());
        }
        if (mqtt.getPassword() != null) {
            options.setPassword(mqtt.getPassword().toCharArray());
        }

        // TLS：EMQX Cloud Serverless 只开放 8883(TLS)/8084(WebSocket-TLS)，
        // 必须为 paho 显式提供 SSLSocketFactory
        if (mqtt.getBroker().startsWith("ssl://")) {
            if (mqtt.isInsecure()) {
                log.warn("⚠️ 物联网 MQTT 已开启 insecure 模式（跳过证书校验）："
                        + "通信仍被加密，但无法验证对端身份，无法防御中间人攻击。"
                        + "仅可用于本机自签证书调试，生产环境必须配置 iot.mqtt.ca-cert 并关闭本项。");
            }
            options.setSocketFactory(
                    IotTlsSupport.createSocketFactory(mqtt.getCaCert(), mqtt.isInsecure()));
        }

        // 回调必须在 connect() 之前注册，否则可能漏掉订阅前到达的消息
        client.setCallback(new BikeMqttCallback(mqtt));

        log.info("正在连接物联网 MQTT broker：{}（clientId={}, cleanSession={}）",
                mqtt.getBroker(), mqtt.getClientId(), mqtt.isCleanSession());
        // 注意：此处不捕获异常，交由 start() 统一处理，保证「连接失败不阻断启动」
        client.connect(options);

        connected.set(true);
        lastError = null;
        log.info("物联网 MQTT 连接成功：{}，已订阅 {}", mqtt.getBroker(), mqtt.getSubscribeTopics());
    }

    /**
     * 解析并准备持久化目录
     * <p>
     * 未显式配置时回落到系统临时目录下的固定子目录，避免污染进程工作目录
     * （详见 {@link IotProperties.Mqtt#getPersistenceDir()} 的说明）。
     *
     * @param mqtt MQTT 配置
     * @return 可写的持久化目录
     */
    private static File resolvePersistenceDir(IotProperties.Mqtt mqtt) {
        String configured = mqtt.getPersistenceDir();
        File dir = (configured == null || configured.isBlank())
                ? new File(System.getProperty("java.io.tmpdir"), "bikesys-mqtt")
                : new File(configured.trim());
        if (!dir.exists() && !dir.mkdirs()) {
            // 目录建不出来时给出明确提示，而不是让 paho 抛一个难懂的 IO 异常
            throw new IllegalStateException(
                    "无法创建 MQTT 持久化目录：" + dir.getAbsolutePath()
                            + "。请确认该路径可写，或通过 iot.mqtt.persistence-dir 指定其它目录");
        }
        log.debug("MQTT 持久化目录：{}", dir.getAbsolutePath());
        return dir;
    }

    /**
     * 应用关闭时断开连接
     * <p>
     * 用 {@code disconnect()} 而非 {@code disconnectForcibly()}：前者会发送
     * DISCONNECT 报文并等待 QoS1 消息完成投递，让未处理完的事件不丢失。
     * 先关闭线程池再断开，避免断开后仍有消息进入已关闭的线程池。
     */
    @PreDestroy
    public void stop() {
        if (ingestExecutor != null) {
            ingestExecutor.shutdown();
            try {
                if (!ingestExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                    log.warn("物联网报文处理线程池未能在 10 秒内结束，强制关闭");
                    ingestExecutor.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ingestExecutor.shutdownNow();
            }
        }
        if (client != null) {
            try {
                if (client.isConnected()) {
                    client.disconnect();
                }
                client.close();
                log.info("物联网 MQTT 连接已关闭");
            } catch (MqttException e) {
                // 关闭阶段的异常无补救价值，记录即可
                log.warn("关闭物联网 MQTT 连接时出错：{}", e.getMessage());
            }
        }
        connected.set(false);
    }

    /**
     * 记录一次成功连接，并在怀疑存在重复 client-id 互踢时告警
     * <p>
     * 判定方式：滑动窗口内「成功连接」次数过高。
     * 稳定运行时应只有启动那一次（以及极偶发的网络抖动重连）；
     * 若 {@value #CHURN_WINDOW_SECONDS} 秒内成功连接达到
     * {@value #CHURN_THRESHOLD} 次，就基本可以断定是互踢，
     * 因为正常的网络故障不会「连上立刻被断」反复发生。
     * <p>
     * 告警按 {@value #CHURN_WARN_INTERVAL_SECONDS} 秒节流：互踢期间每 1.5 秒
     * 就会触发一次本方法，不节流会直接把日志刷爆、反而掩盖问题。
     */
    private void trackSuccessfulConnect() {
        // 【必须先记录本次连接，再统计】
        // 早期版本遗漏了下面这一行，导致队列永远为空、计数恒为 0，
        // 于是「不误报」的断言成了假通过（它通过只是因为永远不报警），
        // 而真正的互踢也永远不会被检出。
        successfulConnects.addLast(System.currentTimeMillis());

        int count = recentConnectCount();

        if (count < CHURN_THRESHOLD) {
            // 【不要在这里维护一个布尔标记】
            // 互踢停止后连接会变得稳定，于是【不再有新连接】、本方法也就不再被调用 ——
            // 若把「是否互踢」存成字段，它将永远停在 true，
            // 既会永久谎报冲突，也会永久压制「连接断开」的 WARN 日志。
            // 因此该状态一律由 recentConnectCount() 在读取时按滑动窗口派生，
            // 窗口过期后自然回到 false。
            return;
        }

        long nowSeconds = System.currentTimeMillis() / 1000L;
        if (nowSeconds - lastChurnWarnAt < CHURN_WARN_INTERVAL_SECONDS) {
            return;
        }
        lastChurnWarnAt = nowSeconds;

        IotProperties.Mqtt mqtt = iotProperties.getMqtt();
        log.warn("⚠️ 物联网 MQTT 疑似「重复 client-id 互踢」：最近 {} 秒内成功连接 {} 次。"
                        + "根因通常是另一个进程用同一个 client-id（{}）连了同一个 broker ——"
                        + "MQTT 规定同 client-id 的新连接会踢掉旧连接，双方遂无限互踢。"
                        + "请确认：① 是否有多个实例在跑（含 IDE 里的那份）；"
                        + "② 多实例部署时每个实例的 iot.mqtt.client-id 必须不同。"
                        + "注意：此状态下会以约每秒一次的频率重建连接，"
                        + "按 EMQX 的「连接分钟」计费口径（不足一分钟向上取整）会迅速耗尽免费额度。",
                CHURN_WINDOW_SECONDS, count, mqtt.getClientId());
    }

    /**
     * 当前是否疑似存在重复 client-id 互踢
     * <p>
     * <b>派生而非存储</b>：滑动窗口内成功连接次数超过阈值即为真。
     * 这样互踢一停、窗口滑过阈值后便自动恢复为 false，不会留下永久假阳性。
     *
     * @return true=疑似互踢
     */
    private boolean isClientIdConflictSuspected() {
        return recentConnectCount() >= CHURN_THRESHOLD;
    }

    /**
     * 接入通道当前状态（供管理端展示）
     * <p>
     * 提供这个方法是为了让「设备在发但系统没反应」这类问题能被快速定位：
     * 如果这里显示未连接，问题在链路层；如果显示已连接但计数不涨，问题在上游设备或主题。
     *
     * @return 状态描述
     */
    public MqttStatus status() {
        IotProperties.Mqtt mqtt = iotProperties.getMqtt();
        boolean isConnected = client != null && client.isConnected();
        int count = recentConnectCount();
        return new MqttStatus(mqtt.isEnabled(), isConnected,
                mqtt.getBroker(), mqtt.getClientId(), lastError,
                count >= CHURN_THRESHOLD, count);
    }

    /**
     * 最近一个窗口内的成功连接次数（供排障界面展示）
     *
     * @return 窗口内成功连接次数
     */
    private int recentConnectCount() {
        long windowStart = System.currentTimeMillis() - CHURN_WINDOW_SECONDS * 1000L;
        // 先按窗口清理，既得到准确的计数，也防止队列在长期运行中无限增长。
        // ConcurrentLinkedDeque 的单次操作是线程安全的；
        // 这里只为统计，并发下的极短暂不一致无关紧要。
        while (!successfulConnects.isEmpty() && successfulConnects.peekFirst() < windowStart) {
            successfulConnects.pollFirst();
        }
        int count = 0;
        for (Long ts : successfulConnects) {
            if (ts >= windowStart) {
                count++;
            }
        }
        return count;
    }

    /**
     * 接入通道状态快照
     *
     * @param enabled                  是否启用了 MQTT 接入
     * @param connected                当前是否已连接
     * @param broker                   broker 地址
     * @param clientId                 客户端ID
     * @param lastError                最近一次失败原因（正常时为 null）
     * @param clientIdConflictSuspected 是否疑似存在重复 client-id 互踢
     * @param recentConnectCount       最近 {@value #CHURN_WINDOW_SECONDS} 秒内的成功连接次数
     */
    public record MqttStatus(boolean enabled, boolean connected, String broker,
                             String clientId, String lastError,
                             boolean clientIdConflictSuspected, int recentConnectCount) {
    }

    /**
     * MQTT 回调实现
     * <p>
     * 实现 {@link MqttCallbackExtended} 而非基础的 {@code MqttCallback}，
     * 因为需要在<b>每次连接成功（含自动重连成功）后重新订阅</b>。
     * 这是自动重连场景下的必踩之坑：broker 重连后订阅关系不会自动恢复，
     * 若不重新订阅，连接看似正常却收不到任何消息（且没有任何报错）。
     */
    private class BikeMqttCallback implements MqttCallbackExtended {

        private final IotProperties.Mqtt mqtt;

        BikeMqttCallback(IotProperties.Mqtt mqtt) {
            this.mqtt = mqtt;
        }

        /**
         * 连接建立/重连成功 → 重新订阅
         * <p>
         * 首次连接与自动重连后都会回调本方法，因此订阅逻辑只需写在这里一处。
         *
         * @param reconnect true=这是自动重连（非首次连接）
         */
        @Override
        public void connectComplete(boolean reconnect, String serverURI) {
            connected.set(true);
            lastError = null;
            if (reconnect) {
                log.info("物联网 MQTT 已自动重连成功：{}", serverURI);
            }
            trackSuccessfulConnect();
            subscribeAll();
        }

        /**
         * 统一订阅入口
         * <p>
         * <b>订阅 QoS 的取值说明</b>：MQTT 规定「消息实际送达的 QoS =
         * min(发布 QoS, 订阅 QoS)」，因此这里对覆盖遥测与事件的主题过滤器
         * 统一用事件 QoS（1）订阅是安全的 —— 遥测以 QoS0 发布，
         * min(0, 1) = 0，仍按 QoS0 处理、不会产生重传流量。
         * <p>
         * 若反过来用 QoS0 订阅，则事件也会退化为 QoS0（min(1, 0) = 0），
         * 关锁事件可能直接丢失 —— 这正是不能想当然按「省流量」压低订阅 QoS 的原因。
         */
        private void subscribeAll() {
            if (client == null) {
                return;
            }
            int subscribeQos = Math.max(mqtt.getQosTelemetry(), mqtt.getQosEvent());
            for (String topicFilter : mqtt.getSubscribeTopics()) {
                try {
                    client.subscribe(topicFilter, subscribeQos);
                    log.info("已订阅物联网主题：{}（QoS{}）", topicFilter, subscribeQos);
                } catch (MqttException e) {
                    // 单个主题订阅失败不应影响其他主题，也不应中断重连流程
                    lastError = "订阅失败：" + topicFilter + " - " + e.getMessage();
                    log.error("订阅物联网主题失败：{} - {}（请检查 broker 侧的主题权限/ACL）",
                            topicFilter, e.getMessage());
                }
            }
            if (mqtt.getSubscribeTopics().size() > 1
                    || !mqtt.getSubscribeTopics().get(0).startsWith("$share/")) {
                log.debug("提示：多实例部署时必须改用共享订阅 $share/bikesys/bike/+/up/#，"
                        + "否则每个实例都会收到同一份消息");
            }
        }

        /**
         * 收到消息 → 交接给单线程处理池
         * <p>
         * 本方法<b>必须快速返回</b>：它在 paho 的网络线程上执行，
         * 在此做数据库事务会阻塞心跳与 ACK，可能被 broker 判定为掉线。
         * 因此只做「解析交给谁」这一步，真正的处理在 iot-ingest 线程完成。
         */
        @Override
        public void messageArrived(String topic, MqttMessage message) {
            byte[] payload = message.getPayload();
            ExecutorService executor = ingestExecutor;
            if (executor == null || executor.isShutdown()) {
                log.warn("报文处理线程池不可用，丢弃消息 topic={}", topic);
                return;
            }
            // 传副本：MQTT 可能复用底层缓冲区，异步处理前必须复制，
            // 否则处理时读到的可能是被后续消息覆盖后的内容
            byte[] copy = payload == null ? new byte[0] : payload.clone();
            executor.execute(() -> iotIngestService.process(topic, copy));
        }

        /**
         * QoS1 消息投递完成（收到 broker 的 PUBACK）
         * 仅用于日志，不参与业务
         */
        @Override
        public void deliveryComplete(IMqttDeliveryToken token) {
            log.trace("物联网 QoS1 消息投递完成");
        }

        /**
         * 连接断开
         * <p>
         * 这里只记录状态，不主动重连 —— 重连由 {@code automaticReconnect=true}
         * 交给 paho 处理（它内部有退避策略，比自行实现更可靠）。
         * <p>
         * <b>注意</b>：若连接是「连上后几秒内就被踢」，根因通常不是网络，
         * 而是<b>另一个进程正用同一个 client-id 抢会话</b>。
         * 该情形由 {@link #trackSuccessfulConnect()} 识别并告警，
         * 此处只记录断开本身。
         */
        @Override
        public void connectionLost(Throwable cause) {
            connected.set(false);
            lastError = cause == null ? "连接丢失" : cause.getMessage();
            if (isClientIdConflictSuspected()) {
                // 互踢期间不逐次刷「连接断开」日志，否则每 1.5 秒一行、淹没真正的问题
                log.debug("物联网 MQTT 连接断开（当前疑似重复 client-id 互踢）：{}",
                        cause == null ? "无原因信息" : cause.getMessage());
                return;
            }
            log.warn("物联网 MQTT 连接断开：{}（将自动重连；期间设备数据不会写入，"
                    + "恢复后由 broker 补发离线期间的事件）",
                    cause == null ? "无原因信息" : cause.getMessage());
        }
    }
}
