package com.bikesys.bikemgmtsys.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 设备影子实体类（每设备一行的「最后已知状态」快照）
 * 对应数据库表 device_shadow，设计说明见 docs/物联网接入方案.md §2.1
 * <p>
 * <b>为什么需要影子表</b>：设备随时可能离线，但系统仍需知道「它离线前的最后状态」
 * （例如判断是开锁还是关锁状态下的失联、电量还剩多少）。不可能每次需要时去问设备。
 * <p>
 * <b>为什么与 telemetry 分开</b>：telemetry 是只追加的历史（会无限增长），
 * 而本表严格「每设备一行」，大小有界，可以放心做全表扫描或与设备台账直接 JOIN。
 * 若把最后状态也存在历史表里，每次读取都要「按时间倒序取第一条」，代价随数据量增长。
 * <p>
 * <b>主键为什么是 deviceId 而不是自增 id</b>：因为语义上「一个设备只有一行」，
 * 用 deviceId 作主键即从数据库层面保证了这一点，无需额外的唯一约束；
 * 同时上报处理时可直接 {@code save} 而不用先查存在性。
 */
@Entity
@Table(name = "device_shadow")
@Data
public class DeviceShadow {

    /**
     * 设备ID
     * 主键（与 device.id 一致，一个设备一行）。
     * 此处仅存外键值，不做关联对象 —— 与项目其他实体一致。
     */
    @Id
    @Column(name = "device_id")
    private Long deviceId;

    /**
     * 设备上报时间
     * <b>仅用于排序与展示，不参与任何计费或超时判定</b>（设备时钟不可信）。
     */
    @Column(name = "reported_at")
    private LocalDateTime reportedAt;

    /**
     * 服务端接收时间（可信时间）
     * 所有超时判定、离线判断都以本字段为准，非空。
     */
    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;

    /**
     * 锁状态
     * 0=关锁 1=开锁。
     * <p>
     * 用 Integer 而非 boolean：需要表达 NULL（从未上报过，状态未知），
     * 且与项目其他状态字段（bike.status、rent_record.status）的写法保持一致。
     * 「未知」与「关锁」是两种不同含义，不能混淆。
     */
    @Column(name = "lock_state", columnDefinition = "TINYINT DEFAULT NULL")
    private Integer lockState;

    /**
     * 电量百分比 0~100
     * 可空：NULL 表示从未上报。
     * TINYINT 的取值范围足够（0~100 远小于 127 上限）。
     */
    @Column(name = "battery", columnDefinition = "TINYINT DEFAULT NULL")
    private Integer battery;

    /**
     * 纬度
     * DECIMAL(10,7)：7 位小数约合 1 厘米精度，足够定位。
     * 用 BigDecimal 而非 double —— 与项目「金额/精度敏感值一律 DECIMAL」的约定一致。
     */
    @Column(name = "lat", precision = 10, scale = 7)
    private BigDecimal lat;

    /**
     * 经度
     */
    @Column(name = "lng", precision = 10, scale = 7)
    private BigDecimal lng;

    /**
     * 速度 km/h
     * DECIMAL(5,2)：最大 999.99，对自行车绰绰有余
     */
    @Column(name = "speed", precision = 5, scale = 2)
    private BigDecimal speed;
}
