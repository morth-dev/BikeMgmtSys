package com.bikesys.bikemgmtsys.dto;

import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.entity.Device;
import com.bikesys.bikemgmtsys.entity.DeviceShadow;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 设备台账展示对象
 * <p>
 * <b>刻意不含 {@code secretHash}（MQTT 密码哈希）</b>：与 UserDTO 不带密码同理，
 * 凭证哈希绝不能出现在接口响应里 —— 一旦进入前端 localStorage 或浏览器缓存，
 * 就等于把设备凭证扩散到了不可控的地方。
 * <p>
 * 新增设备时密码只以明文<b>传入</b>一次（由 Service 立即哈希后丢弃明文），
 * 之后接口永不回传，忘记密码只能重置。
 */
@Data
public class DeviceDTO {

    /** 设备ID */
    private Long id;

    /** 设备编号（同时是 MQTT 用户名） */
    private String deviceNo;

    /** 绑定的车辆ID（null=未绑定） */
    private Long bikeId;

    /** 绑定车辆的编号（便于列表直接展示，无需前端再查） */
    private String bikeNo;

    /** 在线状态：0=离线 1=在线 */
    private Integer online;

    /** 在线状态中文（避免前端各处重复判断） */
    private String onlineName;

    /** 最后一次上报时间（服务端时钟） */
    private LocalDateTime lastOnlineAt;

    /** 固件版本 */
    private String fwVersion;

    /** 是否启用：1=启用 0=停用 */
    private Integer enabled;

    /** 备注 */
    private String remark;

    /**
     * 电量百分比
     * <p>
     * 来自设备影子（最新一次上报），与车辆表上的 battery 同源。
     * null 表示该设备从未上报过电量。
     */
    private Integer battery;

    /** 最近上报纬度（来自影子） */
    private BigDecimal lat;

    /** 最近上报经度（来自影子） */
    private BigDecimal lng;

    /**
     * 数据新鲜度提示
     * <p>
     * 仅展示时间而不加提示时，用户会把几分钟前甚至几小时前的坐标当成「当前位置」。
     * 这里由后端算好文案，保证各处展示口径一致。
     */
    private String freshnessText;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 最后更新时间 */
    private LocalDateTime updatedAt;

    /**
     * 组装展示对象
     *
     * @param device  设备实体
     * @param bike    绑定的车辆（可为 null：未绑定或车辆已删除）
     * @param shadow  设备影子（可为 null：从未上报过）
     * @param minutesAgoOfLastReport 距最后一次上报的分钟数（可为 null：从未上报）
     * @return 设备展示对象
     */
    public static DeviceDTO of(Device device, Bike bike, DeviceShadow shadow,
                               Long minutesAgoOfLastReport) {
        DeviceDTO dto = new DeviceDTO();
        dto.setId(device.getId());
        dto.setDeviceNo(device.getDeviceNo());
        dto.setBikeId(device.getBikeId());
        dto.setBikeNo(bike == null ? null : bike.getBikeNo());
        dto.setOnline(device.getOnline());
        dto.setOnlineName(onlineName(device.getOnline()));
        dto.setLastOnlineAt(device.getLastOnlineAt());
        dto.setFwVersion(device.getFwVersion());
        dto.setEnabled(device.getEnabled());
        dto.setRemark(device.getRemark());
        dto.setCreatedAt(device.getCreatedAt());
        dto.setUpdatedAt(device.getUpdatedAt());

        if (shadow != null) {
            dto.setBattery(shadow.getBattery());
            dto.setLat(shadow.getLat());
            dto.setLng(shadow.getLng());
        }
        dto.setFreshnessText(freshnessText(minutesAgoOfLastReport));
        return dto;
    }

    /**
     * 在线状态中文名
     */
    private static String onlineName(Integer online) {
        if (online == null) {
            return "未知";
        }
        return online == 1 ? "在线" : "离线";
    }

    /**
     * 数据新鲜度文案
     * <p>
     * 分级展示，避免「最近上报：3 天前」这类信息被忽略掉：
     * 超过一天直接给出天数，用户一眼就能判断数据是否已不可信。
     *
     * @param minutesAgo 距最后一次上报的分钟数（null=从未上报）
     * @return 中文文案
     */
    private static String freshnessText(Long minutesAgo) {
        if (minutesAgo == null) {
            return "从未上报";
        }
        if (minutesAgo < 1) {
            return "刚刚上报（数据最新）";
        }
        if (minutesAgo < 60) {
            return minutesAgo + " 分钟前上报";
        }
        long hours = minutesAgo / 60;
        if (hours < 24) {
            return hours + " 小时前上报";
        }
        return (hours / 24) + " 天前上报（数据可能已过时，请勿据此判断当前位置）";
    }
}
