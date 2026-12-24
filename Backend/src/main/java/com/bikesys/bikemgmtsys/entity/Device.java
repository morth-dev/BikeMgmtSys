package com.bikesys.bikemgmtsys.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/**
 * 物联网设备台账实体类
 * 对应数据库表 device，字段与 db/device.sql 建表脚本一一对应
 * <p>
 * 设计说明见 docs/物联网接入方案.md §2.1。
 * <p>
 * <b>本表是「设备」这一物理实体的唯一权威记录</b>：设备编号、凭证哈希、
 * 绑定的车辆、在线状态与上报序号水位线都记在这里。遥测数据（会无限增长的）
 * 不放在本表，分别落在 {@link Telemetry}（历史）与 {@link DeviceShadow}（最新快照）。
 */
@Entity
@Table(name = "device",
        uniqueConstraints = {
                // 设备编号唯一：它是 MQTT 用户名，也是主题里的寻址键，绝不能重复
                @UniqueConstraint(name = "uk_device_no", columnNames = "device_no"),
                // 一辆车最多绑一个设备。这条约束放在数据库层而不是只在 Service 里判断，
                // 因为「同一辆车被两个设备上报」会导致遥测写错车、状态被互相覆盖，
                // 是数据层面的错误，必须由数据库兜底。
                // 注：MySQL 的唯一索引允许多个 NULL，所以「多台设备都未绑定车辆」不会冲突。
                @UniqueConstraint(name = "uk_device_bike", columnNames = "bike_id")
        },
        indexes = {
                // 在线状态是管理端列表的常用筛选条件（查询「当前离线设备」）
                @Index(name = "idx_device_online", columnList = "online")
        })
@Data
public class Device {

    /**
     * 设备ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 设备编号
     * 非空、唯一。同时作为 MQTT 的用户名与主题寻址键（bike/{deviceNo}/up/...）
     */
    @Column(name = "device_no", nullable = false, length = 64)
    private String deviceNo;

    /**
     * MQTT 密码的 BCrypt 哈希
     * <p>
     * <b>为什么不存明文</b>：设备凭证泄露等于任何人都能伪造该车的上报
     * （见方案 §7.4 —— MQTT 3.1.1 订阅者无法辨别发布者身份，凭证就是唯一防线）。
     * 沿用项目已有的 BCrypt 方案（config/PasswordConfig.java），与用户密码同等对待。
     * <p>
     * 长度为 100：BCrypt 输出固定 60 字符，留出余量以便将来更换算法。
     */
    @Column(name = "secret_hash", nullable = false, length = 100)
    private String secretHash;

    /**
     * 绑定的车辆ID
     * 可空：NULL 表示该设备尚未绑定车辆（已入库未装车）。
     * 唯一（见类上的 uk_device_bike）。此处仅存外键值，不做关联对象 —— 与项目
     * 其他实体保持一致（全项目都没有 JPA 关联映射）。
     */
    @Column(name = "bike_id")
    private Long bikeId;

    /**
     * 在线状态
     * 0=离线 1=在线。
     * <p>
     * 判定依据是「最后一次上报距今是否超过阈值」（iot.offline.threshold.seconds），
     * 由定时任务或心跳检查刷新，不是由设备主动上报的字段 —— 设备断电时无法上报自己离线。
     * <p>
     * <b>⚠️ 关键安全约定</b>：设备离线【绝不】等价于「车辆空闲可租」。
     * 否则一辆被骑走却断网的车的会被重复租出。离线只影响 iot_online 这一列，
     * 是否允许租借由独立开关 iot.offline.block.rent 决定（见方案 §5）。
     */
    @Column(name = "online", nullable = false, columnDefinition = "TINYINT NOT NULL DEFAULT 0")
    private Integer online = 0;

    /**
     * 最后一次收到该设备上报的时间（服务端时钟）
     * <p>
     * 刻意使用服务端时间而非设备上报的 ts：设备时钟不可信（可能被篡改或未对时），
     * 任何与计费、超时判定相关的比较都必须基于服务端时间。
     */
    @Column(name = "last_online_at")
    private LocalDateTime lastOnlineAt;

    /**
     * 最近一次开机的随机会话号
     * <p>
     * <b>为什么需要它</b>：设备重启后 seq 会从 1 重新开始。若只用 seq 判断报文新旧，
     * 重启后的 seq=1 会被误判为「比之前的 seq=500 更旧」而全部丢弃，
     * 导致设备重启后再也无法上报。有了 bootId，才能区分「同一次开机内的乱序」
     * （seq 更小 → 丢弃）与「设备重启」（bootId 变化 → seq 重置是正常的）。
     * <p>
     * 与 seq 共同参与 iot_event 的幂等唯一键（见 {@link IotEvent}）。
     */
    @Column(name = "last_boot_id", length = 64)
    private String lastBootId;

    /**
     * 最近一次已处理的上报序号（水位线）
     * <p>
     * 用于新鲜度判断：同一 bootId 下，seq 小于等于本值的报文视为乱序/重复而丢弃。
     * 这是一个只增不减的水位线（bootId 变化时重置）。
     */
    @Column(name = "last_seq", nullable = false, columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private Long lastSeq = 0L;

    /**
     * 固件版本
     * 设备上报的 fw 字段，便于排查「某版本固件行为异常」
     */
    @Column(name = "fw_version", length = 32)
    private String fwVersion;

    /**
     * 是否启用
     * 1=启用 0=停用。
     * 停用（而不是删除）用于：设备返修、凭证疑似泄露需临时切断、设备退役但需保留历史遥测。
     * 停用后其后上报一律丢弃，但不影响已落库的历史数据。
     */
    @Column(name = "enabled", nullable = false, columnDefinition = "TINYINT NOT NULL DEFAULT 1")
    private Integer enabled = 1;

    /**
     * 备注
     */
    @Column(name = "remark", length = 255)
    private String remark;

    /**
     * 创建时间
     * <p>
     * 由 Hibernate 在插入时生成（@CreationTimestamp），不依赖数据库默认值 ——
     * 原因同 {@link Bike#createdAt}：ddl-auto=update 建表时不会应用
     * DEFAULT CURRENT_TIMESTAMP。
     */
    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    /**
     * 最后更新时间
     * 由 Hibernate 在每次更新时刷新（@UpdateTimestamp）
     */
    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /**
     * 乐观锁版本号
     * <p>
     * 本表存在「读-改-写」的并发场景：设备上报处理流水线要更新 last_seq/online，
     * 管理端同时在改绑定关系。没有版本号时，两者会互相覆盖。
     * <p>
     * 写 DEFAULT 0 的原因同 {@link Bike#version}：不加默认值会让任何未指定该列的
     * 裸 INSERT 在 STRICT_TRANS_TABLES 下直接报错。这条坑本项目已经真实踩过一次。
     */
    @Version
    @Column(name = "version", nullable = false,
            columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private Long version;
}
