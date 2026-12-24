package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.IotUplinkMessage;
import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.entity.Device;
import com.bikesys.bikemgmtsys.entity.IotEvent;
import com.bikesys.bikemgmtsys.entity.RentRecord;
import com.bikesys.bikemgmtsys.entity.SystemConfig;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import com.bikesys.bikemgmtsys.repository.DeviceRepository;
import com.bikesys.bikemgmtsys.repository.RentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 物联网报文处理流水线
 * <p>
 * 实现 {@code docs/物联网接入方案.md §4} 的 9 步流水线，以及 §5 的状态权威划分。
 * <p>
 * <b>本类最核心的纪律（也是整个方案最容易出错的地方）</b>：
 * 设备事件引发的状态变更<b>必须复用既有 Service</b>，绝不允许写
 * {@code UPDATE bike SET status = ...}。绕过的后果是：
 * <table border="1">
 *   <tr><th>绕过方式</th><th>后果</th></tr>
 *   <tr><td>直接改车辆状态</td><td>跳过状态机校验，「维修中」的车会被误改成「空闲可租」</td></tr>
 *   <tr><td>直接改车辆状态</td><td>绕过 {@code @Version} 乐观锁，与前台操作并发时互相覆盖</td></tr>
 *   <tr><td>直接改租借单为已归还</td><td>跳过行锁 → 重复上报导致<b>重复结算、押金重复退还</b></td></tr>
 * </table>
 * 最后一条正是本项目已经修复过的高危缺陷。接入 IoT 绝不能让它在新的入口复活 ——
 * 这里通过「一律调用 {@link RentService#returnBike} 与
 * {@link BikeService#changeStatus}」从结构上保证这一点。
 * <p>
 * 流水线与事务边界（每一步的事务归属见 {@link IotPersistenceService} 的说明）：
 * <pre>
 * ① 解析 → ② 查设备 → ③ 事件幂等锚点 → ④ 新鲜度/乱序检查
 * → ⑤ 写遥测+影子 → ⑥ 回写车辆字段 → ⑦ 业务动作判定 → ⑧ 调既有 Service → ⑨ 更新水位线
 * </pre>
 */
@Service
public class IotIngestService {

    private static final Logger log = LoggerFactory.getLogger(IotIngestService.class);

    /** 车辆状态：空闲可租 */
    private static final int BIKE_STATUS_AVAILABLE = 0;

    /** 车辆状态：已租出 */
    private static final int BIKE_STATUS_RENTED = 1;

    /** 车辆状态：维修中 */
    private static final int BIKE_STATUS_REPAIRING = 2;

    /** 车辆状态：已报废 */
    private static final int BIKE_STATUS_SCRAPPED = 3;

    /** 事件处理状态：待处理 */
    private static final int EVENT_PENDING = 0;

    /** 事件处理状态：已处理 */
    private static final int EVENT_PROCESSED = 1;

    /** 事件处理状态：处理失败 */
    private static final int EVENT_FAILED = 2;

    private final DeviceRepository deviceRepository;
    private final BikeRepository bikeRepository;
    private final RentRepository rentRepository;
    private final IotPersistenceService persistenceService;
    private final BikeService bikeService;
    private final RentService rentService;
    private final SystemConfigService systemConfigService;

    // ---------- 运行计数（供管理端展示，便于发现「设备在报但没处理」这类问题） ----------

    private final AtomicLong receivedCount = new AtomicLong();
    private final AtomicLong processedCount = new AtomicLong();
    private final AtomicLong droppedCount = new AtomicLong();
    private final AtomicLong duplicateCount = new AtomicLong();
    private final AtomicLong staleCount = new AtomicLong();
    private final AtomicLong failedCount = new AtomicLong();

    public IotIngestService(DeviceRepository deviceRepository,
                            BikeRepository bikeRepository,
                            RentRepository rentRepository,
                            IotPersistenceService persistenceService,
                            BikeService bikeService,
                            RentService rentService,
                            SystemConfigService systemConfigService) {
        this.deviceRepository = deviceRepository;
        this.bikeRepository = bikeRepository;
        this.rentRepository = rentRepository;
        this.persistenceService = persistenceService;
        this.bikeService = bikeService;
        this.rentService = rentService;
        this.systemConfigService = systemConfigService;
    }

    // ==================================================================
    // 主入口
    // ==================================================================

    /**
     * 处理一条上行报文
     * <p>
     * <b>本方法绝不向外抛异常</b>：它由 MQTT 回调线程调用，一旦抛出异常
     * 会中断回调链路，导致后续消息也无法处理。所有异常在此被吸收并计数，
     * 真实原因写入日志与 {@code iot_event.process_result}。
     *
     * @param topic   MQTT 主题
     * @param payload 负载字节
     */
    public void process(String topic, byte[] payload) {
        receivedCount.incrementAndGet();
        try {
            doProcess(topic, payload);
        } catch (Exception e) {
            // 兜底：任何未预料的异常都不能逃逸到 MQTT 回调线程
            failedCount.incrementAndGet();
            log.error("处理设备报文失败 topic={} payload={}",
                    topic, payload == null ? "null" : new String(payload), e);
        }
    }

    /**
     * 流水线主体
     */
    private void doProcess(String topic, byte[] payload) {
        // ---------- ① 解析 ----------
        IotUplinkMessage msg;
        try {
            msg = IotUplinkMessage.parse(topic, payload);
        } catch (IllegalArgumentException e) {
            // 坏包重试还是坏包，直接丢弃并计数，不做重试
            droppedCount.incrementAndGet();
            log.warn("丢弃无法解析的报文 topic={} 原因={}", topic, e.getMessage());
            return;
        }

        // ---------- 总开关 ----------
        // 默认 false：不接设备时系统行为与升级前完全一致
        if (!systemConfigService.getBoolean(SystemConfig.KEY_IOT_ENABLED, false)) {
            droppedCount.incrementAndGet();
            log.debug("物联网总开关已关闭，忽略上报 deviceNo={}", msg.getDeviceNo());
            return;
        }

        // ---------- ② 查设备 ----------
        Device device = deviceRepository.findByDeviceNo(msg.getDeviceNo()).orElse(null);
        if (device == null) {
            // 未登记的设备一律丢弃：不允许未知来源的数据写入系统
            droppedCount.incrementAndGet();
            log.warn("丢弃未登记设备的上报 deviceNo={}（请先在设备台账中登记）", msg.getDeviceNo());
            return;
        }
        if (device.getEnabled() != null && device.getEnabled() == 0) {
            droppedCount.incrementAndGet();
            log.warn("丢弃已停用设备的上报 deviceNo={} deviceId={}", msg.getDeviceNo(), device.getId());
            return;
        }

        LocalDateTime receivedAt = LocalDateTime.now();
        Long deviceId = device.getId();
        Long bikeId = device.getBikeId();

        // ---------- ③ 事件幂等锚点（仅事件报文） ----------
        // QoS1 语义是「至少一次」，重复投递是必然发生的正常情况，
        // 而非异常。必须在做任何业务动作之前完成去重。
        IotEvent claimedEvent = null;
        if (msg.isEvent()) {
            boolean firstTime = persistenceService.claimEvent(msg, deviceId, bikeId, receivedAt);
            if (!firstTime) {
                duplicateCount.incrementAndGet();
                log.debug("丢弃重复投递的事件 deviceNo={} event={} bootId={} seq={}",
                        msg.getDeviceNo(), msg.getEvent(), msg.getBootId(), msg.getSeq());
                return;
            }
            claimedEvent = persistenceService.findEvent(deviceId, msg.getBootId(), msg.getSeq());
        }

        // ---------- ④ 新鲜度与乱序检查 ----------
        String staleReason = checkFreshness(device, msg);
        if (staleReason != null) {
            staleCount.incrementAndGet();
            log.debug("丢弃陈旧报文 deviceNo={} seq={} 原因={}",
                    msg.getDeviceNo(), msg.getSeq(), staleReason);
            if (claimedEvent != null) {
                // 事件已占位，留痕说明「收到了但按乱序丢弃」，便于事后核查
                persistenceService.markEventProcessed(claimedEvent.getId(),
                        EVENT_PROCESSED, "乱序/陈旧报文，已丢弃：" + staleReason, null);
            }
            return;
        }

        // ---------- ⑤ 写遥测 + 影子（独立事务：客观事实先落库） ----------
        // 遥测与影子只记录「设备报了什么」，与业务处理成败无关，
        // 因此必须早于业务动作、且不受其回滚影响。
        persistenceService.saveTelemetryAndShadow(msg, deviceId, bikeId, receivedAt);

        // ---------- ⑥ 回写车辆遥测字段（独立事务） ----------
        // 内部用批量 UPDATE 只写遥测列，刻意不碰 status，故不影响乐观锁
        persistenceService.updateBikeTelemetry(bikeId, msg, receivedAt);

        // ---------- ⑦⑧ 业务动作 ----------
        if (msg.isEvent()) {
            handleEventAction(msg, claimedEvent, bikeId, receivedAt);
        }

        // ---------- ⑨ 推进设备水位线（同时承担心跳） ----------
        // 放在最后：若上面业务动作失败，水位线不推进，重发的报文有机会被重新处理
        // （对遥测无害；对事件则仍受幂等锚点保护，不会重复执行）
        persistenceService.advanceDeviceWatermark(
                deviceId, msg.getBootId(), msg.getSeq(), msg.getFw(), receivedAt);

        processedCount.incrementAndGet();
    }

    // ==================================================================
    // ④ 新鲜度与乱序检查
    // ==================================================================

    /**
     * 判断报文是否陈旧（乱序到达的旧包）
     * <p>
     * 规则：
     * <ul>
     *   <li>设备水位线为空（首次上报）→ 不陈旧</li>
     *   <li>bootId 与水位线不同（设备重启过）→ 不陈旧，且序号重置是正常的</li>
     *   <li>bootId 相同且 seq ≤ 水位线 → <b>陈旧</b>，丢弃</li>
     * </ul>
     * <b>为什么必须区分 bootId</b>：设备重启后 seq 归零，若只看 seq，
     * 重启后的报文会被全部误判为陈旧而丢弃，设备重启后就再也无法上报。
     *
     * @return 陈旧原因；不陈旧时返回 null
     */
    private String checkFreshness(Device device, IotUplinkMessage msg) {
        String lastBootId = device.getLastBootId();
        if (lastBootId == null || lastBootId.isBlank()) {
            return null;
        }
        if (!lastBootId.equals(msg.getBootId())) {
            // 设备重启过：新一次开机的序号从 1 开始，不是乱序
            return null;
        }
        long lastSeq = device.getLastSeq() == null ? 0L : device.getLastSeq();
        if (msg.getSeq() <= lastSeq) {
            return String.format("同一开机内 seq=%d 未超过已处理水位线 %d",
                    msg.getSeq(), lastSeq);
        }
        return null;
    }

    // ==================================================================
    // ⑦⑧ 事件 → 动作映射（方案 §5）
    // ==================================================================

    /**
     * 事件处理：按方案 §5 的「事件 → 动作映射表」决定做什么
     * <p>
     * <b>硬性规则（方案 §5）</b>：
     * <blockquote>
     * 仅当车辆当前状态 ∈ {0 空闲可租, 1 已租出} 时，设备事件才允许改动状态；
     * 当前状态 ∈ {2 维修中, 3 已报废} 时，设备事件只更新遥测，不动状态。
     * </blockquote>
     * 原因：状态机允许 {@code 2 → 0}（维修完成）。若不加这条守卫，
     * 一次「关锁上报」（例如维修人员在维修区试锁）就会把维修中的车误标为可租。
     */
    private void handleEventAction(IotUplinkMessage msg, IotEvent event,
                                   Long bikeId, LocalDateTime receivedAt) {
        Long eventId = event == null ? null : event.getId();

        if (bikeId == null) {
            // 设备尚未绑定车辆：事件只留痕，无业务动作可做
            persistenceService.markEventProcessed(eventId, EVENT_PROCESSED,
                    "设备未绑定车辆，仅记录事件", null);
            return;
        }

        Bike bike = bikeRepository.findById(bikeId).orElse(null);
        if (bike == null) {
            persistenceService.markEventProcessed(eventId, EVENT_FAILED,
                    "绑定的车辆不存在 bikeId=" + bikeId, null);
            return;
        }

        Integer status = bike.getStatus();
        String eventType = msg.getEvent();

        // ---- 守卫：2 维修中 / 3 已报废 时，设备事件只更新遥测，绝不动状态 ----
        // 这是「人工状态优先」原则的落点，见方案 §5
        if (Objects.equals(status, BIKE_STATUS_REPAIRING)
                || Objects.equals(status, BIKE_STATUS_SCRAPPED)) {
            persistenceService.markEventProcessed(eventId, EVENT_PROCESSED,
                    String.format("车辆当前为「%s」，设备事件只更新遥测，不改状态",
                            statusName(status)), null);
            return;
        }

        // ---- 故障类与围栏类事件：只告警，不自动改状态（需人工确认） ----
        if (isAlertEvent(eventType)) {
            String alarm = String.format("设备告警：车辆「%s」上报 %s，来源 %s，请人工核查",
                    bike.getBikeNo(), eventType, msg.getSource());
            log.warn("{} deviceNo={} bikeNo={}", alarm, msg.getDeviceNo(), bike.getBikeNo());
            // 注意：不自动开维修单 —— 设备判断可能有误，先由人工确认再决定是否送修
            persistenceService.markEventProcessed(eventId, EVENT_PROCESSED, alarm, null);
            return;
        }

        // ---- 开锁事件 ----
        if (IotUplinkMessage.EVENT_LOCK_OPENED.equals(eventType)) {
            if (Objects.equals(status, BIKE_STATUS_AVAILABLE)) {
                // 空闲车本应处于关锁状态，被打开属于异常（疑似盗用或未锁好）
                String alarm = String.format(
                        "异常开锁：车辆「%s」处于「空闲可租」却上报开锁（来源 %s），疑似被盗用或未锁好，请核查",
                        bike.getBikeNo(), msg.getSource());
                log.warn("{} deviceNo={}", alarm, msg.getDeviceNo());
                persistenceService.markEventProcessed(eventId, EVENT_PROCESSED, alarm, null);
            } else {
                // 已租出的车开锁 = 正常骑行中，无需任何动作
                persistenceService.markEventProcessed(eventId, EVENT_PROCESSED,
                        "已租出车辆正常开锁，无操作", null);
            }
            return;
        }

        // ---- 关锁事件 ----
        if (IotUplinkMessage.EVENT_LOCK_CLOSED.equals(eventType)) {
            if (Objects.equals(status, BIKE_STATUS_AVAILABLE)) {
                // 空闲车关锁 = 正常状态，无操作。
                // 也常见于设备重复上报上一次关锁（幂等锚点通常已拦下）
                persistenceService.markEventProcessed(eventId, EVENT_PROCESSED,
                        "空闲车辆关锁，无操作", null);
            } else {
                // 已租出的车关锁 = 还车
                handleLockClosedForRentedBike(msg, eventId, bike);
            }
            return;
        }

        // 未识别的事件类型：留痕但不处理，便于发现固件新增了未知事件
        persistenceService.markEventProcessed(eventId, EVENT_PROCESSED,
                "未识别的事件类型：" + eventType + "，仅记录", null);
    }

    /**
     * 关锁自动归还（方案 §5「关锁自动归还的完整判定」）
     * <p>
     * <b>受 {@code iot.auto.return.enabled} 开关控制，默认关闭</b>：
     * 这个动作会直接结算租金、退还押金（会动钱），必须先人工观察一段时间的
     * 上报准确度（是否误报关锁、是否丢包导致状态错乱），确认可靠后再开启。
     * <p>
     * 关闭时事件仍会留痕为「待人工归还」，不会丢失任何线索。
     */
    private void handleLockClosedForRentedBike(IotUplinkMessage msg, Long eventId, Bike bike) {
        boolean autoReturn = systemConfigService.getBoolean(
                SystemConfig.KEY_IOT_AUTO_RETURN_ENABLED, false);

        List<RentRecord> renting = rentRepository.findByBikeIdAndStatus(
                bike.getId(), RentRecord.STATUS_RENTING);

        if (renting.isEmpty()) {
            // 脏数据：车辆标记为已租出，却没有进行中的租借单。
            // 这不是设备的问题，而是数据不一致，需要自愈：把车放回可租状态。
            // 仍然走 changeStatus 而不是直接写库 —— 状态流转唯一入口不可绕过。
            String reason = String.format(
                    "脏数据：车辆「%s」状态为已租出但无进行中租借单，已自愈为「空闲可租」",
                    bike.getBikeNo());
            log.warn("{} deviceNo={}", reason, msg.getDeviceNo());
            try {
                bikeService.changeStatus(bike.getId(), BIKE_STATUS_AVAILABLE);
                persistenceService.markEventProcessed(eventId, EVENT_PROCESSED, reason, null);
            } catch (Exception e) {
                persistenceService.markEventProcessed(eventId, EVENT_FAILED,
                        "自愈状态失败：" + e.getMessage(), null);
            }
            return;
        }

        if (!autoReturn) {
            // 开关关闭：只留痕，等人工在「归还确认」页处理。
            // 这是刻意的保守策略 —— 宁可让员工点一下，也不要误扣/误退资金。
            persistenceService.markEventProcessed(eventId, EVENT_PROCESSED,
                    String.format("检测到关锁，但自动归还开关未开启（iot.auto.return.enabled=false），"
                            + "租借单 %s 待人工确认归还", renting.get(0).getRentNo()), null);
            return;
        }

        RentRecord record = renting.get(0);
        try {
            // ★ 复用既有归还流程：内部有行锁（findByIdForUpdate）+ 状态校验，
            //   即使幂等锚点被绕过（如运维手工清了 iot_event），
            //   重复调用也只会成功一次，第二次被「该记录不允许归还」拦下。
            //   这是第二道防线，不是唯一防线。
            //   金额由后端按【服务端时间】计算，与前台归还完全同一套算法；
            //   设备上报的 ts 绝不参与计费（设备时钟不可信）。
            rentService.returnBike(record.getId(), null, null, "设备自动归还（关锁上报）");
            String result = String.format("关锁自动归还成功，租借单 %s", record.getRentNo());
            log.info("{} deviceNo={} bikeNo={}", result, msg.getDeviceNo(), bike.getBikeNo());
            persistenceService.markEventProcessed(eventId, EVENT_PROCESSED, result, record.getId());
        } catch (Exception e) {
            // 失败不重试：重试会放大冲突（例如前台同时在归还），
            // 交给前台操作更合适。失败原因完整留痕便于排查。
            log.warn("关锁自动归还失败，租借单 {} deviceNo={}：{}",
                    record.getRentNo(), msg.getDeviceNo(), e.getMessage());
            persistenceService.markEventProcessed(eventId, EVENT_FAILED,
                    "自动归还失败：" + e.getMessage(), record.getId());
        }
    }

    /**
     * 判断是否为「只告警、不自动改状态」的异常类事件
     * 故障类与围栏外都属于「设备报告异常」，需要人工确认后再决定处置，
     * 不自动开维修单 —— 设备判断可能有误（如传感器故障导致的误报）。
     */
    private static boolean isAlertEvent(String eventType) {
        if (eventType == null) {
            return false;
        }
        return eventType.startsWith("FAULT_")
                || IotUplinkMessage.EVENT_GEO_FENCE_OUT.equals(eventType);
    }

    /** 车辆状态的中文名（文案与系统界面保持一致） */
    private static String statusName(Integer status) {
        if (status == null) {
            return "未知";
        }
        return switch (status) {
            case BIKE_STATUS_AVAILABLE -> "空闲可租";
            case BIKE_STATUS_RENTED -> "已租出";
            case BIKE_STATUS_REPAIRING -> "维修中";
            case BIKE_STATUS_SCRAPPED -> "已报废";
            default -> "未知(" + status + ")";
        };
    }

    // ==================================================================
    // 运行计数（管理端可读，用于判断「接入通道是否正常工作」）
    // ==================================================================

    /**
     * 处理统计快照
     * <p>
     * 用于回答「设备明明在发，为什么系统没反应」这类问题：
     * 若 received 在涨但 processed 不涨、dropped/stale 猛涨，
     * 说明报文被丢弃（总开关关闭 / 设备未登记 / 乱序），而非链路不通。
     *
     * @return 各项计数
     */
    public IngestStats stats() {
        return new IngestStats(receivedCount.get(), processedCount.get(), droppedCount.get(),
                duplicateCount.get(), staleCount.get(), failedCount.get());
    }

    /**
     * 流水线计数快照（不可变）
     *
     * @param received   收到的报文总数
     * @param processed  成功处理数
     * @param dropped    丢弃数（坏包/未登记设备/总开关关闭）
     * @param duplicate  重复投递被幂等锚点拦下数
     * @param stale      乱序陈旧报文丢弃数
     * @param failed     处理过程中发生异常的次数
     */
    public record IngestStats(long received, long processed, long dropped,
                              long duplicate, long stale, long failed) {
    }
}
