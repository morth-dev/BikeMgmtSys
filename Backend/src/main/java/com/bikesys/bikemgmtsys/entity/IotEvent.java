package com.bikesys.bikemgmtsys.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 设备事件实体类 —— 同时充当<b>幂等锚点</b>
 * 对应数据库表 iot_event，设计说明见 docs/物联网接入方案.md §2.1 / §4 步骤③
 * <p>
 * <b>本类最重要的一点：{@code uk_event_dedup (device_id, boot_id, seq)} 这个唯一键。</b>
 * <p>
 * 事件主题使用 QoS1 发布，语义是「至少一次」—— <b>重复投递是必然发生的</b>，
 * 不是异常情况（网络抖动、ACK 丢失、客户端重连都会触发重发）。
 * 而重复处理一个 LOCK_CLOSED 事件意味着<b>二次结算、二次退还押金</b>，
 * 是直接的资损。
 * <p>
 * 因此流水线采用「先占位、后处理」：把事件的唯一键作为<b>数据库唯一约束</b>先插入，
 * <ul>
 *   <li>插入成功 → 这是首次收到，继续走业务处理</li>
 *   <li>插入冲突 → 重复投递，立即丢弃，不碰任何业务数据</li>
 * </ul>
 * 相比「先查询是否已存在，不存在再插入」，本方案依靠唯一约束在<b>单条 SQL 内原子完成</b>，
 * 不存在「查与插之间」的竞态窗口，因此对并发重复包同样安全。
 */
@Entity
@Table(name = "iot_event",
        uniqueConstraints = {
                // ★ 幂等锚点：三列组合唯一，即「同一设备、同一次开机、同一个序号」只允许一条。
                // 这是整个防重复机制的落点，绝不能去掉或改成别的列组合。
                @UniqueConstraint(name = "uk_event_dedup",
                        columnNames = {"device_id", "boot_id", "seq"})
        },
        indexes = {
                // 管理端/排障时按时间倒序查看最近事件（索引名加 evt 前缀：
                // MySQL 的索引名在整个库内必须唯一，不能与 telemetry 的索引重名）
                @Index(name = "idx_evt_received", columnList = "received_at"),
                // 查询「处理失败待排查」的事件
                @Index(name = "idx_evt_processed", columnList = "processed")
        })
@Data
public class IotEvent {

    /**
     * 事件ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 设备ID
     * 非空。幂等唯一键的第一列。
     */
    @Column(name = "device_id", nullable = false)
    private Long deviceId;

    /**
     * 当时的绑定车辆ID
     * 冗余存储，理由同 {@link Telemetry#bikeId}：换绑不应改写历史归属
     */
    @Column(name = "bike_id")
    private Long bikeId;

    /**
     * 事件类型
     * LOCK_OPENED 开锁 / LOCK_CLOSED 关锁 / FAULT_* 故障类。
     * 定义在 {@code IotIngestService} 中作为常量。
     */
    @Column(name = "event_type", nullable = false, length = 32)
    private String eventType;

    /**
     * 设备本次开机的会话号
     * 幂等唯一键的第二列。见 {@link Device#lastBootId} 的说明。
     */
    @Column(name = "boot_id", nullable = false, length = 64)
    private String bootId;

    /**
     * 设备上报序号（同一次开机内单调递增）
     * 幂等唯一键的第三列。
     * <p>
     * 用设备序号而非时间戳做去重键，是因为时间戳会因时钟漂移/对时而产生重复或回退，
     * 直接破坏去重语义；而 seq 是设备自己单调递增的整数，天然适合。
     */
    @Column(name = "seq", nullable = false)
    private Long seq;

    /**
     * 设备上报时间
     * 仅用于展示与排序，不参与计费（设备时钟不可信）。
     * 自动归还的计费时间一律用服务端 received_at。
     */
    @Column(name = "reported_at")
    private LocalDateTime reportedAt;

    /**
     * 服务端接收时间（可信时间）
     * 非空。
     */
    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;

    /**
     * 业务处理结果
     * 0=待处理 1=已处理 2=处理失败。
     * <p>
     * <b>为什么先落库再处理</b>：可观测数据（设备报了什么）必须先于业务动作持久化。
     * 若业务处理抛异常导致整个事务回滚，连「设备曾经报过这个事件」都查不到，
     * 排障时就失去了唯一的一手线索。因此事件占位与业务处理分属不同事务
     * （见方案 §4 步骤③与⑥）。
     */
    @Column(name = "processed", nullable = false, columnDefinition = "TINYINT NOT NULL DEFAULT 0")
    private Integer processed = 0;

    /**
     * 处理结果说明或失败原因
     * 成功时记录「做了什么」（如「关锁触发自动归还，单据 J20240925001」），
     * 失败时记录异常信息，便于事后排查而不必翻日志。
     */
    @Column(name = "process_result", length = 255)
    private String processResult;

    /**
     * 若该事件触发了自动归还，记录对应的租借单ID
     * 便于从「设备事件」直接追溯到最后结算的那张单，形成完整证据链。
     */
    @Column(name = "rent_id")
    private Long rentId;
}
