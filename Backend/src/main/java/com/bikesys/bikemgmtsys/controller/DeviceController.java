package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.config.MqttConfig;
import com.bikesys.bikemgmtsys.dto.DeviceDTO;
import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.TelemetryDTO;
import com.bikesys.bikemgmtsys.entity.Device;
import com.bikesys.bikemgmtsys.service.DeviceService;
import com.bikesys.bikemgmtsys.service.IotIngestService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 物联网设备台账接口层
 * <p>
 * 只做 HTTP 转发与参数接收，业务规则与校验全部收敛在 {@link DeviceService}；
 * 校验失败由 Service 抛业务异常，经 GlobalExceptionHandler 统一转 {code, message}。
 * <p>
 * <b>注意本控制器不含任何「改车辆状态」的接口</b>：设备引发的状态变更只发生在
 * {@link IotIngestService} 的流水线内，且必须走既有的
 * {@code BikeService.changeStatus} / {@code RentService.returnBike}。
 * 在这里另开一个改状态的入口，等于绕开状态机与乐观锁，是方案明令禁止的。
 */
@RestController
@RequestMapping("/api/device")
// 解决前端跨域问题（与其它 Controller 保持一致）
@CrossOrigin(origins = "http://localhost:5173")
public class DeviceController {

    private final DeviceService deviceService;
    private final MqttConfig mqttConfig;
    private final IotIngestService iotIngestService;

    public DeviceController(DeviceService deviceService,
                            MqttConfig mqttConfig,
                            IotIngestService iotIngestService) {
        this.deviceService = deviceService;
        this.mqttConfig = mqttConfig;
        this.iotIngestService = iotIngestService;
    }

    // ==================================================================
    // 一、列表与详情
    // ==================================================================

    /**
     * 设备分页 + 多条件查询
     * GET /api/device/page?page=1&size=10&keyword=&online=&enabled=&bound=
     *
     * @param page    页码，从 1 开始
     * @param size    每页条数
     * @param keyword 设备编号关键词
     * @param online  在线状态：0=离线 1=在线
     * @param enabled 启用状态：1=启用 0=停用
     * @param bound   是否已绑定车辆：true/false，不传=全部
     * @return 分页结果
     */
    @GetMapping("/page")
    public PageResult<DeviceDTO> pageDevices(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "10") Integer size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer online,
            @RequestParam(required = false) Integer enabled,
            @RequestParam(required = false) Boolean bound) {
        return deviceService.pageDevices(page, size, keyword, online, enabled, bound);
    }

    /**
     * 设备详情
     * GET /api/device/{id}
     *
     * @param id 设备ID
     * @return 设备详情
     */
    @GetMapping("/{id}")
    public DeviceDTO getDevice(@PathVariable Long id) {
        return deviceService.getDeviceById(id);
    }

    /**
     * 设备总览统计（管理端顶部卡片）
     * GET /api/device/stats
     *
     * @return 总数/在线/离线/已绑定/覆盖率等
     */
    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return deviceService.stats();
    }

    /**
     * 可绑定的设备下拉
     * GET /api/device/bindable?bikeId=
     * <p>
     * 返回「尚未绑定任何车辆的设备」，外加当前车辆已绑定的那台
     * （否则编辑时会看不到自己）。
     *
     * @param bikeId 车辆ID（可选）
     * @return 可绑定设备列表
     */
    @GetMapping("/bindable")
    public List<DeviceDTO> listBindable(@RequestParam(required = false) Long bikeId) {
        return deviceService.listBindableDevices(bikeId);
    }

    // ==================================================================
    // 二、增删改
    // ==================================================================

    /**
     * 新增设备
     * POST /api/device
     * <p>
     * 请求体中的 {@code secretHash} 字段用于<b>传入明文密码</b>（字段名沿用实体名，
     * 但语义是明文）；Service 会立即 BCrypt 哈希后丢弃明文，接口永不回传哈希。
     *
     * @param device 设备信息
     * @return 新增后的设备
     */
    @PostMapping
    public DeviceDTO addDevice(@RequestBody Device device) {
        return deviceService.addDevice(device);
    }

    /**
     * 修改设备信息
     * PUT /api/device/{id}
     * <p>
     * 有意不支持改设备编号与绑定关系：编号是设备身份，绑定有独立接口。
     *
     * @param id     设备ID
     * @param device 待更新字段
     * @return 更新后的设备
     */
    @PutMapping("/{id}")
    public DeviceDTO updateDevice(@PathVariable Long id, @RequestBody Device device) {
        return deviceService.updateDevice(id, device);
    }

    /**
     * 重置设备凭证
     * PUT /api/device/{id}/secret?secret=
     * <p>
     * 用请求参数而不是请求体，避免明文密码出现在请求体日志里。
     *
     * @param id     设备ID
     * @param secret 新的明文密码
     * @return 更新后的设备
     */
    @PutMapping("/{id}/secret")
    public DeviceDTO resetSecret(@PathVariable Long id, @RequestParam String secret) {
        return deviceService.resetSecret(id, secret);
    }

    /**
     * 启用/停用设备
     * PUT /api/device/{id}/enabled?enabled=1
     * <p>
     * 推荐用停用代替删除：停用后上报被丢弃，但历史数据完整保留。
     *
     * @param id      设备ID
     * @param enabled 1=启用 0=停用
     * @return 更新后的设备
     */
    @PutMapping("/{id}/enabled")
    public DeviceDTO changeEnabled(@PathVariable Long id, @RequestParam Integer enabled) {
        return deviceService.changeEnabled(id, enabled);
    }

    /**
     * 删除设备
     * DELETE /api/device/{id}
     * <p>
     * 有遥测或事件记录的设备会被拒绝删除（引用完整性守卫），
     * 因为这些记录失去归属后统计会失真，且事件表是幂等判重的依据。
     *
     * @param id 设备ID
     * @return 操作结果
     */
    @DeleteMapping("/{id}")
    public Map<String, Object> deleteDevice(@PathVariable Long id) {
        deviceService.deleteDevice(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("message", "设备已删除");
        return result;
    }

    // ==================================================================
    // 三、绑定 / 解绑
    // ==================================================================

    /**
     * 绑定设备到车辆
     * PUT /api/device/{id}/bind?bikeId=
     *
     * @param id     设备ID
     * @param bikeId 车辆ID
     * @return 更新后的设备
     */
    @PutMapping("/{id}/bind")
    public DeviceDTO bindBike(@PathVariable Long id, @RequestParam Long bikeId) {
        return deviceService.bindBike(id, bikeId);
    }

    /**
     * 解绑设备与车辆
     * PUT /api/device/{id}/unbind
     *
     * @param id 设备ID
     * @return 更新后的设备
     */
    @PutMapping("/{id}/unbind")
    public DeviceDTO unbindBike(@PathVariable Long id) {
        return deviceService.unbindBike(id);
    }

    // ==================================================================
    // 四、遥测与人工触发
    // ==================================================================

    /**
     * 查询设备遥测历史
     * GET /api/device/{id}/telemetry?from=&to=&limit=
     * <p>
     * 时间范围默认最近 1 小时，跨度上限 7 天 —— 明细数据量过大会拖慢系统。
     *
     * @param id    设备ID
     * @param from  起始时间（ISO 格式，可空）
     * @param to    结束时间（ISO 格式，可空）
     * @param limit 最多条数（默认 100，上限 1000）
     * @return 遥测列表（按时间正序）
     */
    @GetMapping("/{id}/telemetry")
    public List<TelemetryDTO> listTelemetry(
            @PathVariable Long id,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(required = false) Integer limit) {
        return deviceService.listTelemetry(id, from, to, limit);
    }

    /**
     * 查询设备事件历史
     * GET /api/device/{id}/events?limit=
     * <p>
     * 事件是「设备报告了什么 + 系统怎么处理」的完整证据链，
     * 排障（尤其是自动归还为什么没生效）主要靠它。
     *
     * @param id    设备ID
     * @param limit 最多条数（默认 20，上限 200）
     * @return 事件列表（按接收时间倒序）
     */
    @GetMapping("/{id}/events")
    public List<Map<String, Object>> listEvents(
            @PathVariable Long id,
            @RequestParam(required = false) Integer limit) {
        return deviceService.listEvents(id, limit);
    }

    /**
     * 手动触发一次离线判定
     * POST /api/device/refresh-offline
     * <p>
     * 正常情况下离线判定由定时任务完成，这里提供手动入口便于观察与排障。
     * <p>
     * <b>注意</b>：本操作只把超时未上报的设备标记为离线，
     * <b>绝不修改任何车辆的业务状态</b>（离线 ≠ 空闲可租）。
     *
     * @return 本次判定为离线的设备数量
     */
    @PostMapping("/refresh-offline")
    public Map<String, Object> refreshOffline() {
        int changed = deviceService.refreshOfflineStatus();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("offlineCount", changed);
        result.put("message", changed == 0
                ? "没有需要标记为离线的设备"
                : String.format("已将 %d 台超时未上报的设备标记为离线", changed));
        return result;
    }

    // ==================================================================
    // 五、接入通道状态（排障用）
    // ==================================================================

    /**
     * 物联网接入通道运行状态
     * GET /api/device/channel
     * <p>
     * <b>这是排查「设备在发但系统没反应」的第一站</b>：
     * <ul>
     *   <li>{@code mqtt.clientIdConflictSuspected=true} → 有别的进程用同一
     *       client-id 在抢会话（常见于 IDE 与本机同时跑、或线上多实例未区分
     *       client-id）。此时连接会反复「连上即被踢」，设备数据时断时续；</li>
     *   <li>{@code mqtt.connected=false} → 问题在链路层（地址/凭证/证书），
     *       看 {@code mqtt.lastError}；</li>
     *   <li>{@code mqtt.connected=true} 但 {@code ingest.received} 不涨
     *       → 问题在设备侧或主题不匹配（订阅主题、设备是否真在发）；</li>
     *   <li>{@code received} 涨而 {@code processed} 不涨、{@code dropped} 猛涨
     *       → 报文被丢弃（总开关关闭 / 设备未登记 / 乱序）。</li>
     * </ul>
     *
     * @return 通道状态与流水线计数
     */
    @GetMapping("/channel")
    public Map<String, Object> channelStatus() {
        Map<String, Object> result = new LinkedHashMap<>();

        MqttConfig.MqttStatus status = mqttConfig.status();
        Map<String, Object> mqtt = new LinkedHashMap<>();
        mqtt.put("enabled", status.enabled());
        mqtt.put("connected", status.connected());
        mqtt.put("broker", status.broker());
        mqtt.put("clientId", status.clientId());
        mqtt.put("lastError", status.lastError());
        // 互踢诊断：让「设备在发却收不到」能一眼区分是会话被抢还是设备侧问题
        mqtt.put("clientIdConflictSuspected", status.clientIdConflictSuspected());
        mqtt.put("recentConnectCount", status.recentConnectCount());
        result.put("mqtt", mqtt);

        IotIngestService.IngestStats stats = iotIngestService.stats();
        Map<String, Object> ingest = new LinkedHashMap<>();
        ingest.put("received", stats.received());
        ingest.put("processed", stats.processed());
        ingest.put("dropped", stats.dropped());
        ingest.put("duplicate", stats.duplicate());
        ingest.put("stale", stats.stale());
        ingest.put("failed", stats.failed());
        result.put("ingest", ingest);

        return result;
    }
}
