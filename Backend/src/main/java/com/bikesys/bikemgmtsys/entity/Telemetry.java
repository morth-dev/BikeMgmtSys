package com.bikesys.bikemgmtsys.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 设备遥测历史实体类（时序、只追加）
 * 对应数据库表 telemetry，设计说明见 docs/物联网接入方案.md §2.1
 * <p>
 * <b>本表是 IoT 接入后增长最快的表</b>：5 台车按 30 秒间隔上报，
 * 一天约 1.4 万行、一年约 500 万行。因此有两条设计纪律：
 * <ol>
 *   <li><b>只追加，不更新</b>：没有业务需要修改历史遥测；也因此本表不需要
 *       乐观锁版本号（对比 {@link Device} 与 {@link Bike} 都有 version）。</li>
 *   <li><b>读取必须走索引或带时间范围</b>：绝不出现无时间约束的全表扫描。
 *       索引见类上的 {@code @Index} 声明。</li>
 * </ol>
 * <p>
 * 方案 §9 阶段 5 会引入数据保留期与降采样（分区或归档），届时本表需要有
 * 按 received_at 的清理能力，这也是把 received_at 单独建索引的原因。
 */
@Entity
@Table(name = "telemetry",
        indexes = {
                // 主查询模式：「某设备最近一段时间的轨迹」，故是 device_id + received_at 的复合索引。
                // 复合索引的最左前缀是 device_id，所以「按设备查全部历史」也能用上本索引。
                @Index(name = "idx_tel_device_received", columnList = "device_id, received_at"),
                // 为将来的「按时间清理过期数据」与「全局时间范围统计」准备
                @Index(name = "idx_tel_received", columnList = "received_at")
        })
@Data
public class Telemetry {

    /**
     * 遥测记录ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 设备ID
     * 非空。此处仅存外键值，不做关联对象 —— 与项目其他实体一致。
     */
    @Column(name = "device_id", nullable = false)
    private Long deviceId;

    /**
     * 当时的绑定车辆ID（冗余存储）
     * <p>
     * <b>为什么要冗余</b>：设备可以换绑到别的车（或先不绑车）。
     * 如果只靠 device.bike_id 反查，那么设备换绑后，历史轨迹会被错误地归属到新车上。
     * 冗余存一份「上报当时绑的是哪辆车」，历史归属才不会被后来的换绑改写。
     * 代价是换绑时会有一段时间的历史数据仍指向旧车 —— 这是符合事实的。
     */
    @Column(name = "bike_id")
    private Long bikeId;

    /**
     * 设备上报时间
     * 设备自带时钟，仅用于排序与展示，不参与计费/超时判定
     */
    @Column(name = "reported_at")
    private LocalDateTime reportedAt;

    /**
     * 服务端接收时间（可信时间）
     * 非空。计费、超时、离线判定一律以本字段为准
     */
    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;

    /**
     * 锁状态
     * 0=关锁 1=开锁，可空（该条上报未携带锁状态时）
     */
    @Column(name = "lock_state", columnDefinition = "TINYINT DEFAULT NULL")
    private Integer lockState;

    /**
     * 电量百分比 0~100
     */
    @Column(name = "battery", columnDefinition = "TINYINT DEFAULT NULL")
    private Integer battery;

    /**
     * 纬度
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
     */
    @Column(name = "speed", precision = 5, scale = 2)
    private BigDecimal speed;
}
