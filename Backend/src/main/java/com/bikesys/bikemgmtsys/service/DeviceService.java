package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.DeviceDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.TelemetryDTO;
import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.entity.Device;
import com.bikesys.bikemgmtsys.entity.DeviceShadow;
import com.bikesys.bikemgmtsys.entity.SystemConfig;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import com.bikesys.bikemgmtsys.repository.DeviceRepository;
import com.bikesys.bikemgmtsys.repository.DeviceShadowRepository;
import com.bikesys.bikemgmtsys.repository.IotEventRepository;
import com.bikesys.bikemgmtsys.repository.TelemetryRepository;
import jakarta.persistence.criteria.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 物联网设备台账业务层
 * <p>
 * 负责设备登记、绑定/解绑车辆、启停、在线判定与遥测查询。
 * 设计说明见 {@code docs/物联网接入方案.md}。
 * <p>
 * <b>本类最重要的一条规则：绑定关系的权威来源是 {@code device.bike_id}。</b>
 * 车辆表上的 {@code bike.device_id} 只是为查询性能而做的镜像，
 * 两者必须在<b>同一个事务内一起写</b>，且任何地方都不得单独修改镜像字段。
 * 一旦不一致，以 {@code device.bike_id} 为准（数据库唯一约束 uk_device_bike 守着那一侧）。
 */
@Service
public class DeviceService {

    private static final Logger log = LoggerFactory.getLogger(DeviceService.class);

    /** 设备编号最大长度（与 device.device_no 列长度一致） */
    private static final int MAX_DEVICE_NO_LENGTH = 64;

    /** 备注最大长度（与 device.remark 列长度一致） */
    private static final int MAX_REMARK_LENGTH = 255;

    /** 设备凭证明文的最小长度：太短的密码在 MQTT 上是可暴力猜测的 */
    private static final int MIN_SECRET_LENGTH = 8;

    /** 单页最大条数（与其他模块保持一致的上限） */
    private static final int MAX_PAGE_SIZE = 100;

    /** 在线状态：离线 / 在线 */
    private static final int ONLINE_OFFLINE = 0;
    private static final int ONLINE_ONLINE = 1;

    /** 启用状态：停用 / 启用 */
    private static final int ENABLED_NO = 0;
    private static final int ENABLED_YES = 1;

    /** 车辆不可绑定设备的状态：已报废（终态，装了也没意义） */
    private static final int BIKE_STATUS_SCRAPPED = 3;

    private final DeviceRepository deviceRepository;
    private final DeviceShadowRepository deviceShadowRepository;
    private final TelemetryRepository telemetryRepository;
    private final IotEventRepository iotEventRepository;
    private final BikeRepository bikeRepository;
    private final PasswordEncoder passwordEncoder;
    private final SystemConfigService systemConfigService;

    public DeviceService(DeviceRepository deviceRepository,
                         DeviceShadowRepository deviceShadowRepository,
                         TelemetryRepository telemetryRepository,
                         IotEventRepository iotEventRepository,
                         BikeRepository bikeRepository,
                         PasswordEncoder passwordEncoder,
                         SystemConfigService systemConfigService) {
        this.deviceRepository = deviceRepository;
        this.deviceShadowRepository = deviceShadowRepository;
        this.telemetryRepository = telemetryRepository;
        this.iotEventRepository = iotEventRepository;
        this.bikeRepository = bikeRepository;
        this.passwordEncoder = passwordEncoder;
        this.systemConfigService = systemConfigService;
    }

    // ==================================================================
    // 一、增 —— 设备登记
    // ==================================================================

    /**
     * 新增设备
     * <p>
     * 设备编号是 MQTT 用户名与主题寻址键，必须唯一且不能事后修改
     * （改了等于换了一台设备，历史数据全部对不上）。
     *
     * @param device 设备实体（须含 deviceNo、明文 secret）
     * @return 新增后的设备
     */
    @Transactional
    public DeviceDTO addDevice(Device device) {
        String deviceNo = normalizeDeviceNo(device == null ? null : device.getDeviceNo());

        // 明文密码由调用方通过 secretHash 字段暂存传入 —— 这里立即哈希，
        // 明文不被保存到任何地方（与 UserService 处理注册密码的方式一致）
        String rawSecret = device.getSecretHash();
        validateSecret(rawSecret);

        if (deviceRepository.existsByDeviceNo(deviceNo)) {
            throw new BizException(String.format("设备编号「%s」已存在，请换一个", deviceNo));
        }

        Device entity = new Device();
        entity.setDeviceNo(deviceNo);
        entity.setSecretHash(passwordEncoder.encode(rawSecret));
        entity.setEnabled(ENABLED_YES);
        entity.setOnline(ONLINE_OFFLINE);
        entity.setRemark(truncate(device.getRemark(), MAX_REMARK_LENGTH));

        // 允许在登记时就绑定车辆（现场安装时一步到位）
        if (device.getBikeId() != null) {
            bindBikeInternal(entity, device.getBikeId());
        }

        Device saved = deviceRepository.save(entity);
        log.info("登记物联网设备：deviceNo={} bikeId={}", deviceNo, saved.getBikeId());
        return toDTO(saved);
    }

    // ==================================================================
    // 二、改 —— 信息维护
    // ==================================================================

    /**
     * 修改设备信息
     * <p>
     * <b>有意不允许修改 deviceNo</b>：它是设备身份，改了会让已落库的遥测与事件
     * 全部指向「另一台设备」，且 MQTT 凭证与主题也要同步改。
     * 换设备应当新增一台、停用旧的那台。
     * <p>
     * 也不在此处改绑定关系：绑定有独立接口，避免「改个备注顺手把车换了」这类误操作。
     *
     * @param id     设备ID
     * @param device 待更新的字段（deviceNo/bikeId/online/lastSeq 均被忽略）
     * @return 更新后的设备
     */
    @Transactional
    public DeviceDTO updateDevice(Long id, Device device) {
        Device db = requireDevice(id);
        db.setRemark(truncate(device.getRemark(), MAX_REMARK_LENGTH));
        // 固件版本一般由设备上报自动更新，这里允许人工订正（例如上报字段有误）
        if (StringUtils.hasText(device.getFwVersion())) {
            db.setFwVersion(device.getFwVersion().trim());
        }
        return toDTO(deviceRepository.save(db));
    }

    /**
     * 重置设备凭证（MQTT 密码）
     * <p>
     * 用途：凭证疑似泄露、或设备返厂后重新烧录。旧密码立即失效。
     *
     * @param id        设备ID
     * @param newSecret 新的明文密码
     * @return 更新后的设备
     */
    @Transactional
    public DeviceDTO resetSecret(Long id, String newSecret) {
        validateSecret(newSecret);
        Device db = requireDevice(id);
        db.setSecretHash(passwordEncoder.encode(newSecret));
        log.info("重置设备凭证：deviceNo={}", db.getDeviceNo());
        return toDTO(deviceRepository.save(db));
    }

    /**
     * 启用/停用设备
     * <p>
     * <b>停用而不是删除</b>是设备退役的推荐做法：停用后其后上报一律被丢弃，
     * 但历史遥测与事件完整保留，统计口径不会突变。
     *
     * @param id      设备ID
     * @param enabled 1=启用 0=停用
     * @return 更新后的设备
     */
    @Transactional
    public DeviceDTO changeEnabled(Long id, Integer enabled) {
        if (enabled == null || (enabled != ENABLED_YES && enabled != ENABLED_NO)) {
            throw new BizException("启用状态只能为 1（启用）或 0（停用）");
        }
        Device db = requireDevice(id);
        db.setEnabled(enabled);
        if (enabled == ENABLED_NO) {
            // 停用即视为离线：否则界面会长期显示一台「在线但已停用」的设备，令人困惑
            db.setOnline(ONLINE_OFFLINE);
            // 必须同步车辆侧镜像：否则车辆会继续显示「在线」，
            // 当「离线禁止租借」开启时，一台已停用设备仍会被当作可租车辆放行
            if (db.getBikeId() != null) {
                bikeRepository.updateIotOnline(db.getBikeId(), ONLINE_OFFLINE);
            }
        }
        log.info("{}物联网设备：deviceNo={}", enabled == ENABLED_YES ? "启用" : "停用", db.getDeviceNo());
        return toDTO(deviceRepository.save(db));
    }

    // ==================================================================
    // 三、绑定 / 解绑
    // ==================================================================

    /**
     * 绑定设备到车辆
     * <p>
     * 校验三件事，缺一不可：
     * <ol>
     *   <li>车辆存在且未报废；</li>
     *   <li>该车辆未被其他设备绑定（一个车只能一个设备）；</li>
     *   <li>该设备自身当前未绑定其他车辆。</li>
     * </ol>
     * 数据库层的唯一约束会兜底第 2 条，但提前校验能给出友好提示
     * （否则用户看到的是 SQL 约束冲突）。
     *
     * @param deviceId 设备ID
     * @param bikeId   车辆ID
     * @return 更新后的设备
     */
    @Transactional
    public DeviceDTO bindBike(Long deviceId, Long bikeId) {
        if (bikeId == null) {
            throw new BizException("车辆ID不能为空");
        }
        Device device = requireDevice(deviceId);
        bindBikeInternal(device, bikeId);
        Device saved = deviceRepository.save(device);
        log.info("设备绑定车辆：deviceNo={} bikeId={}", saved.getDeviceNo(), bikeId);
        return toDTO(saved);
    }

    /**
     * 解绑设备与车辆
     * <p>
     * 解绑后设备仍存在、仍可上报，只是上报数据不再归属任何车辆
     * （设备可先入库、后装车）。
     *
     * @param deviceId 设备ID
     * @return 更新后的设备
     */
    @Transactional
    public DeviceDTO unbindBike(Long deviceId) {
        Device device = requireDevice(deviceId);
        Long oldBikeId = device.getBikeId();
        if (oldBikeId != null) {
            // 同时清掉车辆侧的镜像字段：deviceId 与 iotOnline 都要回退，
            // iotOnline 传 null 表示回到「未装设备」态（三态语义，见 Bike#getIotOnline）
            bikeRepository.updateDeviceBinding(oldBikeId, null, null);
        }
        device.setBikeId(null);
        Device saved = deviceRepository.save(device);
        log.info("设备解绑车辆：deviceNo={} 原bikeId={}", saved.getDeviceNo(), oldBikeId);
        return toDTO(saved);
    }

    /**
     * 绑定关系的内部实现（新增与绑定共用）
     * <p>
     * <b>必须在事务内调用</b>，且保证 {@code device.bike_id}（权威）
     * 与 {@code bike.device_id}（镜像）一起更新。
     */
    private void bindBikeInternal(Device device, Long bikeId) {
        Bike bike = bikeRepository.findById(bikeId)
                .orElseThrow(() -> BizException.notFound("车辆不存在或已被删除"));

        if (bike.getStatus() != null && bike.getStatus() == BIKE_STATUS_SCRAPPED) {
            throw new BizException(String.format(
                    "车辆「%s」已报废，不建议再安装设备；如需复用请先恢复车辆状态",
                    bike.getBikeNo()));
        }

        // 该车是否已被别的设备占用
        if (device.getId() != null
                && deviceRepository.existsByBikeIdAndIdNot(bikeId, device.getId())) {
            throw new BizException(String.format(
                    "车辆「%s」已绑定其它设备，请先解绑原设备", bike.getBikeNo()));
        }
        if (device.getId() == null && deviceRepository.findByBikeId(bikeId).isPresent()) {
            throw new BizException(String.format(
                    "车辆「%s」已绑定其它设备，请先解绑原设备", bike.getBikeNo()));
        }

        // 该设备原本绑着另一辆车：先把旧车的镜像清掉
        Long oldBikeId = device.getBikeId();
        if (oldBikeId != null && !oldBikeId.equals(bikeId)) {
            bikeRepository.updateDeviceBinding(oldBikeId, null, null);
            log.info("设备换绑：deviceNo={} 由 bikeId={} 改为 bikeId={}",
                    device.getDeviceNo(), oldBikeId, bikeId);
        }

        device.setBikeId(bikeId);
        // 维护车辆侧镜像。用批量 UPDATE 而不是实体 save()：避免递增车辆 @Version
        // 而与租借/维修的状态流转争抢版本号（详见 BikeRepository.updateDeviceBinding）
        // iotOnline 必须一并写入：否则车辆会停在 NULL，语义上变成「没装设备」，
        // 误导 checkRentableByIot 的租借限制与列表展示。
        bikeRepository.updateDeviceBinding(bikeId, device.getId(), device.getOnline());
    }

    // ==================================================================
    // 四、删
    // ==================================================================

    /**
     * 删除设备
     * <p>
     * <b>引用完整性守卫</b>：本项目实体之间没有 JPA 关联映射，因此
     * {@code ddl-auto=update} 不会生成任何外键约束，删除不会被数据库拦住。
     * 若直接删除，会留下无归属的遥测与事件（列表显示空白设备名），
     * 更严重的是事件表是<b>幂等锚点</b> —— 删掉它意味着「是否已处理过」失去依据，
     * 设备重发同一个 seq 会被当成新事件再次处理，可能造成重复结算。
     * <p>
     * 因此有上报记录的设备<b>只能停用，不能删除</b>。
     *
     * @param id 设备ID
     */
    @Transactional
    public void deleteDevice(Long id) {
        Device device = requireDevice(id);

        if (device.getBikeId() != null) {
            throw new BizException(String.format(
                    "设备「%s」仍绑定着车辆，请先解绑再删除", device.getDeviceNo()));
        }

        long telemetryCount = telemetryRepository.countByDeviceId(id);
        if (telemetryCount > 0) {
            throw new BizException(String.format(
                    "设备「%s」已有 %d 条遥测记录，删除会让历史轨迹失去归属，无法删除；"
                            + "如需停用该设备，请改为「停用」",
                    device.getDeviceNo(), telemetryCount));
        }

        long eventCount = iotEventRepository.countByDeviceId(id);
        if (eventCount > 0) {
            throw new BizException(String.format(
                    "设备「%s」已有 %d 条事件记录，删除会破坏幂等判重依据（可能导致重复结算），无法删除；"
                            + "如需停用该设备，请改为「停用」",
                    device.getDeviceNo(), eventCount));
        }

        // 影子随设备一并清理：它没有任何独立价值，留着只会成为孤儿数据
        deviceShadowRepository.deleteByDeviceId(id);
        deviceRepository.delete(device);
        log.info("删除物联网设备：deviceNo={}", device.getDeviceNo());
    }

    // ==================================================================
    // 五、查 —— 列表 / 详情 / 遥测
    // ==================================================================

    /**
     * 设备分页 + 多条件查询
     *
     * @param page    页码，从 1 开始
     * @param size    每页条数
     * @param keyword 设备编号关键词（模糊）
     * @param online  在线状态：0=离线 1=在线
     * @param enabled 启用状态：1=启用 0=停用
     * @param bound   是否已绑定车辆：true=只看已绑定，false=只看未绑定，null=全部
     * @return 分页结果
     */
    public PageResult<DeviceDTO> pageDevices(Integer page, Integer size, String keyword,
                                             Integer online, Integer enabled, Boolean bound) {
        int pageNo = (page == null || page < 1) ? 1 : page;
        int pageSize = (size == null || size < 1) ? 10 : Math.min(size, MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(pageNo - 1, pageSize,
                Sort.by(Sort.Direction.DESC, "id"));

        Page<Device> result = deviceRepository.findAll(
                buildSpec(keyword, online, enabled, bound), pageable);
        return PageResult.of(result, toDTOMapper(result.getContent()));
    }

    /**
     * 设备详情
     *
     * @param id 设备ID
     * @return 设备详情
     */
    public DeviceDTO getDeviceById(Long id) {
        return toDTO(requireDevice(id));
    }

    /**
     * 查询某设备的遥测历史
     * <p>
     * <b>时间范围必填</b>：telemetry 是增长最快的表，无界查询会随运行时间推移
     * 逐渐拖垮系统。默认回看 1 小时，上限 7 天。
     *
     * @param deviceId 设备ID
     * @param from     起始时间（可空，默认 1 小时前）
     * @param to       结束时间（可空，默认现在）
     * @param limit    最多返回条数（默认 100，上限 1000）
     * @return 按时间正序的遥测列表
     */
    public List<TelemetryDTO> listTelemetry(Long deviceId, LocalDateTime from,
                                            LocalDateTime to, Integer limit) {
        requireDevice(deviceId);
        LocalDateTime end = to == null ? LocalDateTime.now() : to;
        LocalDateTime start = from == null ? end.minusHours(1) : from;
        if (start.isAfter(end)) {
            throw new BizException("起始时间不能晚于结束时间");
        }
        // 上限 7 天：再长的时间跨度应当走统计/降采样，而不是拉明细
        if (Duration.between(start, end).toDays() > 7) {
            throw new BizException("查询范围不能超过 7 天，请缩小时间范围（明细数据量过大会拖慢系统）");
        }
        int max = (limit == null || limit < 1) ? 100 : Math.min(limit, 1000);

        return telemetryRepository
                .findByDeviceIdAndReceivedAtBetweenOrderByReceivedAtAsc(deviceId, start, end)
                .stream()
                .limit(max)
                .map(TelemetryDTO::of)
                .toList();
    }

    /**
     * 查询某设备的事件历史（排障用）
     * <p>
     * 事件表记录「设备报告了什么 + 系统怎么处理」，是排障的主要依据：
     * 尤其当自动归还未生效时，可从 {@code processResult} 直接看到原因
     * （开关未开 / 车辆状态为维修中 / 归还失败的具体报错）。
     *
     * @param deviceId 设备ID
     * @param limit    最多返回条数（默认 20，上限 200）
     * @return 按接收时间倒序的事件列表（字段已转为前端友好的中文）
     */
    public List<Map<String, Object>> listEvents(Long deviceId, Integer limit) {
        requireDevice(deviceId);
        int max = (limit == null || limit < 1) ? 20 : Math.min(limit, 200);
        return iotEventRepository
                .findByDeviceIdOrderByReceivedAtDesc(deviceId, PageRequest.of(0, max))
                .stream()
                .map(event -> {
                    Map<String, Object> item = new java.util.LinkedHashMap<>();
                    item.put("id", event.getId());
                    item.put("eventType", event.getEventType());
                    item.put("eventTypeName", eventTypeName(event.getEventType()));
                    item.put("bootId", event.getBootId());
                    item.put("seq", event.getSeq());
                    item.put("bikeId", event.getBikeId());
                    item.put("reportedAt", event.getReportedAt());
                    item.put("receivedAt", event.getReceivedAt());
                    item.put("processed", event.getProcessed());
                    item.put("processedName", processedName(event.getProcessed()));
                    item.put("processResult", event.getProcessResult());
                    item.put("rentId", event.getRentId());
                    return item;
                })
                .toList();
    }

    /** 事件类型中文名 */
    private static String eventTypeName(String eventType) {
        if (eventType == null) {
            return "未知";
        }
        return switch (eventType) {
            case "LOCK_OPENED" -> "开锁";
            case "LOCK_CLOSED" -> "关锁";
            case "FAULT_BATTERY" -> "电池故障";
            case "FAULT_TIRE" -> "车胎故障";
            case "GEO_FENCE_OUT" -> "驶出围栏";
            default -> eventType;
        };
    }

    /** 事件处理状态中文名 */
    private static String processedName(Integer processed) {
        if (processed == null) {
            return "未知";
        }
        return switch (processed) {
            case 0 -> "待处理";
            case 1 -> "已处理";
            case 2 -> "处理失败";
            default -> "未知";
        };
    }

    /**
     * 设备总览统计（管理端卡片）
     *
     * @return 含总数、在线数、离線数、已绑定数的统计
     */
    public Map<String, Object> stats() {
        long total = deviceRepository.count();
        long online = deviceRepository.countByOnline(ONLINE_ONLINE);
        long offline = deviceRepository.countByOnline(ONLINE_OFFLINE);
        long bound = deviceRepository.countByBikeIdNotNull();
        long totalBikes = bikeRepository.count();

        Map<String, Object> stats = new java.util.LinkedHashMap<>();
        stats.put("total", total);
        stats.put("online", online);
        stats.put("offline", offline);
        stats.put("bound", bound);
        stats.put("unbound", total - bound);
        stats.put("totalBikes", totalBikes);
        // 车队设备覆盖率：已装设备的车辆占比，用于评估改造进度
        stats.put("coverageRate", totalBikes == 0 ? 0.0
                : Math.round(bound * 1000.0 / totalBikes) / 10.0);
        return stats;
    }

    /**
     * 下拉用的设备列表（未绑定车辆 + 指定车辆已绑定的设备）
     * <p>
     * 供「绑定设备」弹窗使用：可选项是「尚未绑定任何车辆的设备」，
     * 加上「当前车辆已经绑定的那台」（否则编辑时会看不到自己）。
     *
     * @param bikeId 车辆ID（可空：纯新增绑定场景）
     * @return 可绑定的设备列表
     */
    public List<DeviceDTO> listBindableDevices(Long bikeId) {
        List<Device> all = deviceRepository.findAll(Sort.by(Sort.Direction.ASC, "deviceNo"));
        return all.stream()
                .filter(device -> device.getBikeId() == null
                        || (bikeId != null && bikeId.equals(device.getBikeId())))
                .map(this::toDTO)
                .toList();
    }

    // ==================================================================
    // 六、心跳与离线判定
    // ==================================================================

    /**
     * 标记长时间未上报的设备为离线
     * <p>
     * <b>为什么必须由服务端主动判定</b>：设备断电后无法上报「我离线了」，
     * 离线只能由「多久没收到上报」反推。
     * <p>
     * <b>⚠️ 最危险的一点：离线绝不等于「车辆空闲可租」。</b>
     * 一辆被骑走却断网的车如果被当成空闲，会被重复租出。
     * 因此本方法<b>只改设备与车辆上的在线标记，绝不触碰 vehicle.status</b>。
     * 「离线车能否被租借」由独立开关 {@code iot.offline.block.rent} 决定，
     * 那是租借流程的职责，不是本方法的职责。
     *
     * @return 本次判定为离线的设备数量
     */
    @Transactional
    public int refreshOfflineStatus() {
        int thresholdSeconds = systemConfigService.getInt(
                SystemConfig.KEY_IOT_OFFLINE_THRESHOLD,
                SystemConfig.DEFAULT_IOT_OFFLINE_THRESHOLD);
        LocalDateTime deadline = LocalDateTime.now().minusSeconds(thresholdSeconds);

        List<Device> onlineDevices = deviceRepository.findByOnline(ONLINE_ONLINE);
        int changed = 0;
        for (Device device : onlineDevices) {
            LocalDateTime last = device.getLastOnlineAt();
            if (last == null || last.isBefore(deadline)) {
                device.setOnline(ONLINE_OFFLINE);
                deviceRepository.save(device);
                // 此处不单独写 bike.iot_online：统一交给下面的对账方法，
                // 保证「设备判离线」与「车辆镜像」要么一起提交、要么一起回滚，
                // 不留下 device 已离线而 bike 仍显示在线的中间态。
                changed++;
                log.info("设备判定离线：deviceNo={} 最后上报={}（阈值 {} 秒）",
                        device.getDeviceNo(), last, thresholdSeconds);
            }
        }

        // 用一条 SQL 全量对账镜像，而不是在循环里逐车比对（避免 N+1）
        int fixed = bikeRepository.reconcileIotOnlineMirror();
        if (fixed > 0) {
            log.info("车辆在线镜像已对账修正 {} 条（以 device.online 为权威，未触碰任何车辆状态）", fixed);
        }

        return changed;
    }

    /**
     * 判断某车辆当前是否可被租借（受离线限制开关控制）
     * <p>
     * 供租借流程调用。语义：
     * <ul>
     *   <li>开关关闭（默认）→ 恒返回 true，即不因设备问题阻碍业务；</li>
     *   <li>开关打开 → 车辆未装设备、或设备离线时，禁止租借。</li>
     * </ul>
     * <b>注意本方法不修改任何数据</b>，只是给租借流程一个判定依据。
     *
     * @param bike 车辆实体
     * @return 空字符串=允许；非空=拒绝原因
     */
    public String checkRentableByIot(Bike bike) {
        if (bike == null) {
            return "";
        }
        boolean blockWhenOffline = systemConfigService.getBoolean(
                SystemConfig.KEY_IOT_OFFLINE_BLOCK_RENT, false);
        if (!blockWhenOffline) {
            return "";
        }
        if (bike.getDeviceId() == null) {
            return String.format("车辆「%s」未安装物联网设备，「离线禁止租借」已开启，无法办理",
                    bike.getBikeNo());
        }
        if (bike.getIotOnline() == null || bike.getIotOnline() != ONLINE_ONLINE) {
            return String.format("车辆「%s」的设备当前离线，「离线禁止租借」已开启，无法办理；"
                    + "请确认设备供电与网络，或关闭该限制", bike.getBikeNo());
        }
        return "";
    }

    // ==================================================================
    // 工具方法
    // ==================================================================

    /**
     * 查设备，不存在则抛 404
     *
     * @param id 设备ID
     * @return 设备实体
     */
    public Device requireDevice(Long id) {
        if (id == null) {
            throw new BizException("设备ID不能为空");
        }
        return deviceRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("设备不存在或已被删除"));
    }

    /**
     * 构造分页查询条件（条件为空则不参与 SQL，与项目其他模块一致）
     */
    private Specification<Device> buildSpec(String keyword, Integer online,
                                            Integer enabled, Boolean bound) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(keyword)) {
                predicates.add(cb.like(root.get("deviceNo"), "%" + keyword.trim() + "%"));
            }
            if (online != null) {
                predicates.add(cb.equal(root.get("online"), online));
            }
            if (enabled != null) {
                predicates.add(cb.equal(root.get("enabled"), enabled));
            }
            if (bound != null) {
                predicates.add(bound
                        ? cb.isNotNull(root.get("bikeId"))
                        : cb.isNull(root.get("bikeId")));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /** 实体 → DTO（单个，按需查车辆与影子） */
    private DeviceDTO toDTO(Device device) {
        Bike bike = device.getBikeId() == null ? null
                : bikeRepository.findById(device.getBikeId()).orElse(null);
        DeviceShadow shadow = deviceShadowRepository.findById(device.getId()).orElse(null);
        return DeviceDTO.of(device, bike, shadow, minutesSince(device.getLastOnlineAt()));
    }

    /**
     * 返回一个批量转换函数
     * <p>
     * 列表场景下先一次性把涉及的车辆与影子全部查出（各一次 IN 查询），
     * 再在内存里组装，避免逐条查询造成的 N+1 —— 与项目其他模块的
     * 「批量装配跨表字段」约定一致。
     */
    private Function<Device, DeviceDTO> toDTOMapper(List<Device> devices) {
        List<Long> bikeIds = devices.stream()
                .map(Device::getBikeId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, Bike> bikeMap = bikeIds.isEmpty() ? Map.of()
                : bikeRepository.findAllById(bikeIds).stream()
                        .collect(Collectors.toMap(Bike::getId, b -> b));

        List<Long> deviceIds = devices.stream().map(Device::getId).toList();
        Map<Long, DeviceShadow> shadowMap = deviceIds.isEmpty() ? Map.of()
                : deviceShadowRepository.findByDeviceIdIn(deviceIds).stream()
                        .collect(Collectors.toMap(DeviceShadow::getDeviceId, s -> s));

        return device -> DeviceDTO.of(device,
                device.getBikeId() == null ? null : bikeMap.get(device.getBikeId()),
                shadowMap.get(device.getId()),
                minutesSince(device.getLastOnlineAt()));
    }

    /** 距指定时间过去了多少分钟（null 表示从未有过该时间） */
    private static Long minutesSince(LocalDateTime time) {
        if (time == null) {
            return null;
        }
        return Duration.between(time, LocalDateTime.now()).toMinutes();
    }

    /** 校验并归一化设备编号 */
    private static String normalizeDeviceNo(String deviceNo) {
        if (!StringUtils.hasText(deviceNo)) {
            throw new BizException("设备编号不能为空");
        }
        String trimmed = deviceNo.trim();
        if (trimmed.length() > MAX_DEVICE_NO_LENGTH) {
            throw new BizException("设备编号不能超过 " + MAX_DEVICE_NO_LENGTH + " 个字符");
        }
        // 设备编号会拼进 MQTT 主题（bike/{deviceNo}/up/...），
        // 含 / 或 + 或 # 会破坏主题层级与通配符语义，导致消息路由异常
        if (trimmed.contains("/") || trimmed.contains("+") || trimmed.contains("#")) {
            throw new BizException("设备编号不能包含 / + # 这三个字符（会破坏 MQTT 主题结构）");
        }
        return trimmed;
    }

    /** 校验设备凭证明文 */
    private static void validateSecret(String secret) {
        if (!StringUtils.hasText(secret)) {
            throw new BizException("设备凭证（MQTT 密码）不能为空");
        }
        if (secret.trim().length() < MIN_SECRET_LENGTH) {
            throw new BizException("设备凭证长度不能少于 " + MIN_SECRET_LENGTH
                    + " 位（设备凭证泄露等于可伪造该车上报，需足够强度）");
        }
    }

    /** 截断到列长度以内，避免超长写入时报 SQL 错误 */
    private static String truncate(String text, int maxLength) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }
}
