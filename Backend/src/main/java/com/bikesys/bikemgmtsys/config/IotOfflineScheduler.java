package com.bikesys.bikemgmtsys.config;

import com.bikesys.bikemgmtsys.entity.SystemConfig;
import com.bikesys.bikemgmtsys.service.DeviceService;
import com.bikesys.bikemgmtsys.service.SystemConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 物联网设备离线巡检定时任务（方案 §9 阶段 4）
 * <p>
 * 背景：{@code iot.offline.threshold.seconds}（默认 300 秒）这个配置项本身
 * 只是「多久算离线」的判定阈值，它<b>不会自己触发任何检查</b>。
 * 在引入本任务之前，设备拔电后 {@code device.online} 与 {@code bike.iot_online}
 * 永远不会自动翻成离线 —— 配置在前端设置页看得见、也能改，
 * 却没有任何东西执行它。本类补上这个执行者。
 *
 * <h3>为什么用 {@code @ConditionalOnProperty} 让整个 Bean 不存在</h3>
 * 若改为「Bean 常驻 + 方法内判断开关」，则 {@code iot.mqtt.enabled=false} 时
 * 所有设备的 {@code last_online_at} 都停止更新，巡检会把<b>全部设备</b>判为离线。
 * 万一此时「离线禁止租借」（{@code iot.offline.block.rent}）恰好开着，
 * 整个系统将无法租出任何一辆车 —— 一个由「关闭 IoT」触发的全站故障。
 * 让 Bean 根本不存在，是比运行时判断更硬的保证：关闭 IoT 时本类完全不参与运行。
 *
 * <h3>即使 MQTT 已启用，仍要检查总开关</h3>
 * {@code iot.mqtt.enabled}（连接层）与 {@code iot.enabled}（业务层总开关）
 * 是两个独立开关。只连了 broker 但业务总开关关闭时，所有报文都在
 * {@code IotIngestService} 第 2 步被丢弃，{@code last_online_at} 同样会冻结。
 * 此时若照常巡检，会得出「设备全离线」的结论。而总开关关闭的语义是
 * 「系统以纯人工模式运行」，不该凭空产生离线告警，故此处一并跳过。
 *
 * <h3>检测延迟</h3>
 * 轮询周期为 {@value #SCAN_INTERVAL_MS} 毫秒。设备真正逾期的时刻是
 * {@code last_online_at + 阈值}，而标记动作发生在之后的第一次扫描，
 * 因此实际检测延迟为「阈值 + 最多一个轮询周期」。
 * 这是轮询的固有特性，不是把阈值调小就能消除的；
 * 本类<b>不会</b>为了压低这个延迟而擅自缩小配置里的阈值。
 */
@Component
@ConditionalOnProperty(prefix = "iot.mqtt", name = "enabled", havingValue = "true")
public class IotOfflineScheduler {

    private static final Logger log = LoggerFactory.getLogger(IotOfflineScheduler.class);

    /**
     * 扫描周期（毫秒）
     * <p>
     * 10 秒是一次 {@code device} 表上走 {@code idx_device_online} 索引的
     * 轻量查询（只取 online=1 的少量行），开销远低于其带来的检测及时性收益。
     */
    private static final long SCAN_INTERVAL_MS = 10_000L;

    private final DeviceService deviceService;
    private final SystemConfigService systemConfigService;

    /** 记录上一次的业务总开关状态，用于「只提示一次」而不是每 10 秒刷一行日志 */
    private volatile Boolean lastEnabledState = null;

    public IotOfflineScheduler(DeviceService deviceService,
                               SystemConfigService systemConfigService) {
        this.deviceService = deviceService;
        this.systemConfigService = systemConfigService;
    }

    /**
     * 周期性巡检
     * <p>
     * 本方法<b>绝不向外抛异常</b>：定时任务里抛出的异常虽不会终止后续调度，
     * 但会打出整段堆栈、掩盖真正的问题。此处统一收敛为一行 WARN，
     * 让「数据库暂时不可用」之类的偶发故障不至于让人误以为调度器已死。
     */
    @Scheduled(fixedDelay = SCAN_INTERVAL_MS, initialDelay = SCAN_INTERVAL_MS)
    public void scheduledRefreshOffline() {
        try {
            boolean enabled = systemConfigService.getBoolean(SystemConfig.KEY_IOT_ENABLED, false);
            if (!enabled) {
                // 只在状态翻转的那一次提示，避免每 10 秒重复刷屏
                if (lastEnabledState == null || lastEnabledState) {
                    log.info("物联网业务总开关（iot.enabled）为关闭，离线巡检暂停；"
                            + "开启后自动恢复");
                }
                lastEnabledState = false;
                return;
            }
            if (lastEnabledState != null && !lastEnabledState) {
                log.info("物联网业务总开关已开启，离线巡检恢复");
            }
            lastEnabledState = true;

            int changed = deviceService.refreshOfflineStatus();
            if (changed > 0) {
                log.info("离线巡检完成：本轮新判定 {} 台设备离线（车辆状态未作任何改动）", changed);
            }
        } catch (Exception e) {
            // 吸收异常：不让一次数据库抖动打断整个调度链
            log.warn("离线巡检执行失败，本轮跳过（不影响业务，下轮自动重试）：{}", e.getMessage());
        }
    }
}
