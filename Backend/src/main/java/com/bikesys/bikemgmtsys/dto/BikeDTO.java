package com.bikesys.bikemgmtsys.dto;

import com.bikesys.bikemgmtsys.entity.Bike;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 车辆列表/详情展示对象
 * <p>
 * 相比实体 Bike 多一个 typeName 字段：
 * bike 表只存 type_id（外键值），前端列表要直接显示“山地车/公路车”这类类型名称，
 * 由 Service 层查 bike_type 后填充，避免把连表结果塞回实体。
 */
@Data
public class BikeDTO {

    /** 车辆ID */
    private Long id;

    /** 车辆编号（如 B20240001） */
    private String bikeNo;

    /** 车辆类型ID（关联 bike_type.id） */
    private Long typeId;

    /** 车辆类型名称（由 Service 层填充，前端直接展示） */
    private String typeName;

    /** 品牌 */
    private String brand;

    /** 状态：0空闲可租 1已租出 2维修中 3已报废 */
    private Integer status;

    /** 当前停放位置 */
    private String location;

    /** 入库/购买日期 */
    private LocalDate purchaseDate;

    /** 备注 */
    private String remark;

    /** 创建时间 */
    private LocalDateTime createdAt;

    /** 最后更新时间 */
    private LocalDateTime updatedAt;

    // ==================================================================
    // 物联网（IoT）字段 —— 设计见 docs/物联网接入方案.md §2.2
    //
    // 为什么列表也要带上这 4 个字段：车辆列表页需要直接展示
    // 「电量 / 在线 / 当前位置」，若不带则前端必须逐车再查一次设备接口（N+1）。
    // 这些值是 bike 表上的【镜像列】，由设备上报流水线批量更新。
    // ==================================================================

    /** 绑定的物联网设备ID（null=未安装设备） */
    private Long deviceId;

    /**
     * 设备在线状态：0=离线 1=在线 null=未装设备
     * <p>
     * <b>三态而非二态</b>：「未装设备」与「装了但离线」含义不同 ——
     * 前者不应触发离线告警，后者可能是被盗或故障。前端应按三态分别展示。
     */
    private Integer iotOnline;

    /** 设备电量百分比 0~100（null=未上报） */
    private Integer battery;

    /** 最近上报纬度（null=未上报） */
    private BigDecimal lat;

    /** 最近上报经度（null=未上报） */
    private BigDecimal lng;

    /**
     * 最后一次收到该车设备上报的时间（服务端时钟）
     * <p>
     * 展示坐标时<b>必须同时展示本时间</b>，否则用户会把几分钟前
     * 甚至几小时前的坐标当成「当前位置」。
     */
    private LocalDateTime lastOnlineAt;

    /**
     * 由实体 + 类型名称组装展示对象
     *
     * @param bike     车辆实体
     * @param typeName 该车辆所属类型名称（类型已被删除等情况下可为 null）
     * @return 列表/详情用的 DTO
     */
    public static BikeDTO of(Bike bike, String typeName) {
        BikeDTO dto = new BikeDTO();
        dto.setId(bike.getId());
        dto.setBikeNo(bike.getBikeNo());
        dto.setTypeId(bike.getTypeId());
        dto.setTypeName(typeName);
        dto.setBrand(bike.getBrand());
        dto.setStatus(bike.getStatus());
        dto.setLocation(bike.getLocation());
        dto.setPurchaseDate(bike.getPurchaseDate());
        dto.setRemark(bike.getRemark());
        dto.setCreatedAt(bike.getCreatedAt());
        dto.setUpdatedAt(bike.getUpdatedAt());
        // 物联网镜像字段：直接透传，null 表示未装设备/未上报
        dto.setDeviceId(bike.getDeviceId());
        dto.setIotOnline(bike.getIotOnline());
        dto.setBattery(bike.getBattery());
        dto.setLat(bike.getLat());
        dto.setLng(bike.getLng());
        dto.setLastOnlineAt(bike.getLastOnlineAt());
        return dto;
    }
}
