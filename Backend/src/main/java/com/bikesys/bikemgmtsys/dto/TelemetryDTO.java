package com.bikesys.bikemgmtsys.dto;

import com.bikesys.bikemgmtsys.entity.Telemetry;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 遥测记录展示对象
 * <p>
 * 用于「车辆轨迹 / 设备最近上报」类界面。
 */
@Data
public class TelemetryDTO {

    /** 记录ID */
    private Long id;

    /** 设备ID */
    private Long deviceId;

    /** 上报时的绑定车辆ID */
    private Long bikeId;

    /** 设备上报时间（设备时钟不可信，仅供排序展示） */
    private LocalDateTime reportedAt;

    /** 服务端接收时间（可信时间） */
    private LocalDateTime receivedAt;

    /** 锁状态：0=关锁 1=开锁 null=未上报 */
    private Integer lockState;

    /** 锁状态中文 */
    private String lockStateName;

    /** 电量百分比 */
    private Integer battery;

    /** 纬度 */
    private BigDecimal lat;

    /** 经度 */
    private BigDecimal lng;

    /** 速度 km/h */
    private BigDecimal speed;

    /**
     * 组装展示对象
     *
     * @param telemetry 遥测实体
     * @return 展示对象
     */
    public static TelemetryDTO of(Telemetry telemetry) {
        TelemetryDTO dto = new TelemetryDTO();
        dto.setId(telemetry.getId());
        dto.setDeviceId(telemetry.getDeviceId());
        dto.setBikeId(telemetry.getBikeId());
        dto.setReportedAt(telemetry.getReportedAt());
        dto.setReceivedAt(telemetry.getReceivedAt());
        dto.setLockState(telemetry.getLockState());
        dto.setLockStateName(lockStateName(telemetry.getLockState()));
        dto.setBattery(telemetry.getBattery());
        dto.setLat(telemetry.getLat());
        dto.setLng(telemetry.getLng());
        dto.setSpeed(telemetry.getSpeed());
        return dto;
    }

    /**
     * 锁状态中文名
     * <p>
     * 注意三态：「未上报」与「关锁」含义完全不同 ——
     * 前者表示设备没报这个字段（可能是老固件），后者是明确的物理状态。
     */
    private static String lockStateName(Integer lockState) {
        if (lockState == null) {
            return "未上报";
        }
        return lockState == 1 ? "开锁" : "关锁";
    }
}
