package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.IotUplinkMessage;
import com.bikesys.bikemgmtsys.entity.Device;
import com.bikesys.bikemgmtsys.entity.DeviceShadow;
import com.bikesys.bikemgmtsys.entity.IotEvent;
import com.bikesys.bikemgmtsys.entity.Telemetry;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import com.bikesys.bikemgmtsys.repository.DeviceRepository;
import com.bikesys.bikemgmtsys.repository.DeviceShadowRepository;
import com.bikesys.bikemgmtsys.repository.IotEventRepository;
import com.bikesys.bikemgmtsys.repository.TelemetryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 物联网报文持久化层
 * <p>
 * <b>为什么把持久化单独拆成一个 Bean，而不写在 {@link IotIngestService} 里</b>：
 * 方案 §4 要求遥测写入、影子更新、车辆字段回写、事件占位等步骤各自处于
 * <b>独立事务</b>（任何一步失败都不能回滚掉「设备上报过」这个客观事实）。
 * 而 Spring 的 {@code @Transactional} 依赖代理生效 —— <b>同一个类内部的方法调用
 * 不会走代理</b>，在 {@code IotIngestService} 里调用自身的 {@code @Transactional}
 * 方法，事务注解会被完全忽略，独立事务也就无从谈起。
 * 拆成独立 Bean 后，跨 Bean 调用经代理转发，每个方法的事务边界才真实成立。
 * <p>
 * <b>本类的纪律</b>：
 * <ol>
 *   <li>只负责「如实记录」，不含任何业务判断（例如「关锁是否该归还」属于
 *       {@link IotIngestService} 的职责）；</li>
 *   <li><b>绝不修改 {@code bike.status}</b> —— 状态变更必须走
 *       {@code BikeService.changeStatus}，本类只碰遥测列。</li>
 * </ol>
 */
@Service
public class IotPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(IotPersistenceService.class);

    private final DeviceRepository deviceRepository;
    private final DeviceShadowRepository deviceShadowRepository;
    private final TelemetryRepository telemetryRepository;
    private final IotEventRepository iotEventRepository;
    private final BikeRepository bikeRepository;

    public IotPersistenceService(DeviceRepository deviceRepository,
                                 DeviceShadowRepository deviceShadowRepository,
                                 TelemetryRepository telemetryRepository,
                                 IotEventRepository iotEventRepository,
                                 BikeRepository bikeRepository) {
        this.deviceRepository = deviceRepository;
        this.deviceShadowRepository = deviceShadowRepository;
        this.telemetryRepository = telemetryRepository;
        this.iotEventRepository = iotEventRepository;
        this.bikeRepository = bikeRepository;
    }

    // ==================================================================
    // 一、事件幂等锚点（方案 §4 步骤③）
    // ==================================================================

    /**
     * 抢占式占位一条事件（幂等锚点）
     * <p>
     * 详见 {@link IotEventRepository#tryClaimEvent}。本方法只做一层薄封装，
     * 把「返回 1/0」翻译成布尔语义，让调用点的意图更清晰。
     *
     * @return true=首次收到（可继续处理），false=重复投递（必须放弃）
     */
    @Transactional
    public boolean claimEvent(IotUplinkMessage msg, Long deviceId, Long bikeId,
                              LocalDateTime receivedAt) {
        LocalDateTime reportedAt = toReportedAt(msg.getTs());
        int affected = iotEventRepository.tryClaimEvent(
                deviceId, bikeId, msg.getEvent(), msg.getBootId(), msg.getSeq(),
                reportedAt, receivedAt);
        return affected > 0;
    }

    /**
     * 查询刚占位的事件（取回自增主键以便回写处理结果）
     * <p>
     * 原生 INSERT 不回传主键，因此占位后需要按幂等键再查一次。
     *
     * @return 事件记录；若已被并发清理则返回 null
     */
    @Transactional(readOnly = true)
    public IotEvent findEvent(Long deviceId, String bootId, Long seq) {
        return iotEventRepository.findByDeviceIdAndBootIdAndSeq(deviceId, bootId, seq)
                .orElse(null);
    }

    /**
     * 回写事件的处理结果
     * <p>
     * 方案 §4 步骤⑧：业务动作无论成功或失败都要留痕 ——
     * 成功记「做了什么」，失败记原因，避免只靠翻日志排障。
     *
     * @param eventId       事件ID
     * @param processed     处理状态：1已处理 2处理失败
     * @param processResult 结果说明或失败原因（截断至 255 字符以内）
     * @param rentId        若触发自动归还，记录租借单ID（可为 null）
     */
    @Transactional
    public void markEventProcessed(Long eventId, Integer processed,
                                   String processResult, Long rentId) {
        if (eventId == null) {
            return;
        }
        iotEventRepository.findById(eventId).ifPresent(event -> {
            event.setProcessed(processed);
            event.setProcessResult(truncate(processResult, 255));
            if (rentId != null) {
                event.setRentId(rentId);
            }
            iotEventRepository.save(event);
        });
    }

    /**
     * 回写事件的处理结果（按幂等键定位）
     * <p>
     * 用于占位与处理之间发生了写库动作、导致实体需要重新定位的场景。
     */
    @Transactional
    public void markEventProcessed(Long deviceId, String bootId, Long seq,
                                   Integer processed, String processResult, Long rentId) {
        iotEventRepository.findByDeviceIdAndBootIdAndSeq(deviceId, bootId, seq)
                .ifPresent(event -> {
                    event.setProcessed(processed);
                    event.setProcessResult(truncate(processResult, 255));
                    if (rentId != null) {
                        event.setRentId(rentId);
                    }
                    iotEventRepository.save(event);
                });
    }

    // ==================================================================
    // 二、遥测与影子（方案 §4 步骤⑤）
    // ==================================================================

    /**
     * 追加一条遥测历史，并更新设备影子
     * <p>
     * 两件事放在<b>同一个事务</b>里是有意的：它们都是「对同一次上报的记录」，
     * 要么都写成功、要么都不写，不存在「历史有、影子没有」的中间态。
     * （而它与车辆字段回写分属不同事务，见下一节。）
     *
     * @param msg        解析后的报文
     * @param deviceId   设备ID
     * @param bikeId     当时的绑定车辆ID（可空）
     * @param receivedAt 服务端接收时间
     */
    @Transactional
    public void saveTelemetryAndShadow(IotUplinkMessage msg, Long deviceId, Long bikeId,
                                       LocalDateTime receivedAt) {
        Telemetry telemetry = new Telemetry();
        telemetry.setDeviceId(deviceId);
        telemetry.setBikeId(bikeId);
        telemetry.setReportedAt(toReportedAt(msg.getTs()));
        telemetry.setReceivedAt(receivedAt);
        telemetry.setLockState(msg.getLock());
        telemetry.setBattery(msg.getBattery());
        telemetry.setLat(msg.getLat());
        telemetry.setLng(msg.getLng());
        telemetry.setSpeed(msg.getSpeed());
        telemetryRepository.save(telemetry);

        // 影子是「每设备一行」的 upsert：存在则覆盖，不存在则新建。
        // 主键就是 deviceId，因此用 findById 即可，无需额外查询条件。
        DeviceShadow shadow = deviceShadowRepository.findById(deviceId).orElse(null);
        if (shadow == null) {
            shadow = new DeviceShadow();
            shadow.setDeviceId(deviceId);
        }
        shadow.setReportedAt(telemetry.getReportedAt());
        shadow.setReceivedAt(receivedAt);
        // 只有报文里确实带了的字段才覆盖，避免「这次没报电量」把已知电量清成 NULL
        if (msg.getLock() != null) {
            shadow.setLockState(msg.getLock());
        }
        if (msg.getBattery() != null) {
            shadow.setBattery(msg.getBattery());
        }
        if (msg.getLat() != null) {
            shadow.setLat(msg.getLat());
        }
        if (msg.getLng() != null) {
            shadow.setLng(msg.getLng());
        }
        if (msg.getSpeed() != null) {
            shadow.setSpeed(msg.getSpeed());
        }
        deviceShadowRepository.save(shadow);
    }

    // ==================================================================
    // 三、车辆遥测字段回写（方案 §4 步骤⑥）
    // ==================================================================

    /**
     * 把遥测回写到车辆表的展示字段（电量/位置/心跳）
     * <p>
     * <b>独立事务</b>：即使后续的离线巡检或业务动作失败，车辆上的最新位置
     * 也应当已经可见。
     * <p>
     * 用批量 UPDATE 而非实体 save()，理由见
     * {@link BikeRepository#updateTelemetry}：高频写入需要绕过
     * {@code @Version}，且该方法只触碰遥测列、与 status 列集不相交，
     * 因此不会削弱状态流转的乐观锁保证。
     *
     * @param bikeId 车辆ID（为 null 时不回写：设备未绑定车辆）
     */
    @Transactional
    public void updateBikeTelemetry(Long bikeId, IotUplinkMessage msg, LocalDateTime receivedAt) {
        if (bikeId == null) {
            return;
        }
        int affected = bikeRepository.updateTelemetry(
                bikeId, msg.getBattery(), msg.getLat(), msg.getLng(), receivedAt);
        if (affected == 0) {
            // 车辆可能在设备上报后被删除（正常情况下 deleteBike 会因引用校验而拒绝，
            // 但历史数据或手工改库可能造成这种状态），记一笔便于发现异常。
            log.warn("回写车辆遥测失败：车辆不存在 bikeId={} deviceNo={}",
                    bikeId, msg.getDeviceNo());
        }
    }

    // ==================================================================
    // 四、设备水位线（方案 §4 步骤⑨，同时承担心跳）
    // ==================================================================

    /**
     * 推进设备的上报水位线，并标记为在线
     * <p>
     * 水位线（lastBootId + lastSeq）是新鲜度判断的依据，必须<b>只增不减</b>：
     * 乱序包可能在较新的报文之后到达，若无条件写入就会把水位线拉低，
     * 导致后续正常报文被误判为陈旧而全部丢弃。
     * 因此这里显式比较，只在「确实是新报文」时才推进。
     * <p>
     * 收到任何合法上报都视为「设备在线」，故顺带把 online 置 1（心跳语义）。
     *
     * @param deviceId   设备ID
     * @param bootId     本次开机的会话号
     * @param seq        本次上报序号
     * @param fwVersion  固件版本（可空，仅在报文带 fw 时更新）
     * @param receivedAt 服务端接收时间
     */
    @Transactional
    public void advanceDeviceWatermark(Long deviceId, String bootId, Long seq,
                                       String fwVersion, LocalDateTime receivedAt) {
        Device device = deviceRepository.findById(deviceId).orElse(null);
        if (device == null) {
            return;
        }
        boolean sameBoot = bootId != null && bootId.equals(device.getLastBootId());
        long currentSeq = device.getLastSeq() == null ? 0L : device.getLastSeq();
        boolean shouldAdvance = !sameBoot
                || seq == null
                || seq > currentSeq;

        if (shouldAdvance) {
            device.setLastBootId(bootId);
            if (seq != null) {
                device.setLastSeq(seq);
            }
        }
        device.setOnline(1);
        device.setLastOnlineAt(receivedAt);
        if (fwVersion != null && !fwVersion.isBlank()) {
            device.setFwVersion(fwVersion);
        }
        deviceRepository.save(device);
    }

    // ==================================================================
    // 五、工具方法
    // ==================================================================

    /**
     * 设备侧毫秒时间戳 → LocalDateTime
     * <p>
     * <b>仅用于记录与排序</b>。设备时钟不可信，所有计费/超时判定一律使用
     * 服务端时间（{@code receivedAt}），因此本方法的结果绝不参与任何金额计算。
     *
     * @param epochMillis 毫秒时间戳（可空）
     * @return 对应时间；入参为空时返回 null（表达「设备未提供时间」，
     *         而不是回落到当前时间 —— 那会伪造出一个看似可信的时间）
     */
    public static LocalDateTime toReportedAt(Long epochMillis) {
        if (epochMillis == null) {
            return null;
        }
        // 用 ofEpochMilli 按 UTC+8 转换，与 application.yaml 中
        // serverTimezone=Asia/Shanghai 的库时区保持一致
        return LocalDateTime.ofEpochSecond(
                epochMillis / 1000,
                (int) ((epochMillis % 1000) * 1_000_000),
                java.time.ZoneOffset.ofHours(8));
    }

    /**
     * 截断字符串到指定长度
     * 防止超长内容写库时因列长度限制抛异常，导致「记录处理结果」这个动作本身失败。
     */
    private static String truncate(String text, int maxLength) {
        if (text == null) {
            return null;
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }
}
