package com.bikesys.bikemgmtsys.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 自行车信息实体类
 * 对应数据库表 bike，字段与 bike.sql 建表脚本一一对应
 */
@Entity
@Table(name = "bike")
@Data
public class Bike {

    /**
     * 车辆ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 车辆编号
     * 非空、唯一
     */
    @Column(name = "bike_no", nullable = false, unique = true)
    private String bikeNo;

    /**
     * 车辆类型ID
     * 非空，关联 bike_type 表 id（此处仅存外键值，不做关联对象）
     */
    @Column(name = "type_id", nullable = false)
    private Long typeId;

    /**
     * 品牌
     */
    @Column(name = "brand")
    private String brand;

    /**
     * 车辆状态
     * 0=空闲可租 1=已租出 2=维修中 3=已报废
     */
    @Column(name = "status", nullable = false)
    private Integer status = 0;

    /**
     * 当前停放位置
     */
    @Column(name = "location")
    private String location;

    /**
     * 入库/购买日期
     */
    @Column(name = "purchase_date")
    private LocalDate purchaseDate;

    /**
     * 备注
     */
    @Column(name = "remark")
    private String remark;

    // ==================================================================
    // 以下 6 个字段为物联网（IoT）接入新增，设计见 docs/物联网接入方案.md §2.2
    //
    // 全部可空（NULL 表示「未装设备」或「尚未上报」），这是刻意的：
    //   1. 存量车辆没有设备，NULL 才能表达这个事实（0 会被误读为「离线」）；
    //   2. 本项目的 e2e 测试与 db/*.sql 存在大量裸 SQL INSERT，
    //      NOT NULL 且无默认值的列会让它们全部报错 —— 这条坑已经真实踩过一次
    //      （乐观锁 version 列曾导致 statistics-e2e.py 29 项断言集体失败）。
    // ==================================================================

    /**
     * 绑定的物联网设备ID
     * <p>
     * <b>⚠️ 绑定关系的权威来源是 {@code device.bike_id}，不是本字段。</b>
     * 本字段是<b>反规范化镜像</b>，存在的唯一理由是性能：车辆列表页要展示
     * 「电量/在线/最后上报」而遥测写入要反查车辆，有了它就能避免每次都 JOIN device 表。
     * <p>
     * <b>纪律</b>：本字段<b>只能由 DeviceService 的绑定/解绑方法在同一个事务内</b>
     * 与 {@code device.bike_id} 一起写入，其他任何地方都不得单独修改它。
     * 一旦两者不一致，以 {@code device.bike_id} 为准（唯一约束 uk_device_bike
     * 在数据库层守护着那一侧）。
     */
    @Column(name = "device_id")
    private Long deviceId;

    /**
     * 设备在线状态（镜像自 {@code device.online}）
     * 0=离线 1=在线 NULL=未装设备。
     * <p>
     * <b>注意三态而非二态</b>：「未装设备」与「装了但离线」是不同含义 ——
     * 前者不应触发任何离线告警，后者可能是被盗或故障。
     * <p>
     * <b>⚠️ 离线绝不等于空闲可租</b>。详见 {@link Device#online}。
     */
    @Column(name = "iot_online", columnDefinition = "TINYINT DEFAULT NULL")
    private Integer iotOnline;

    /**
     * 设备电量百分比 0~100
     * 用于运维预警（电量低的车辆优先更换电池/充电）
     */
    @Column(name = "battery", columnDefinition = "TINYINT DEFAULT NULL")
    private Integer battery;

    /**
     * 最近上报的纬度
     * 用于「车辆现在在哪」的实时展示。历史轨迹请查 telemetry 表。
     */
    @Column(name = "lat", precision = 10, scale = 7)
    private BigDecimal lat;

    /**
     * 最近上报的经度
     */
    @Column(name = "lng", precision = 10, scale = 7)
    private BigDecimal lng;

    /**
     * 最后收到该车设备上报的时间（服务端时钟）
     * 用于判断「数据新鲜度」：展示时应同时给出本时间，
     * 否则用户会把几分钟前甚至几小时前的坐标当成「当前位置」。
     */
    @Column(name = "last_online_at")
    private LocalDateTime lastOnlineAt;

    /**
     * 创建时间
     * <p>
     * 由 Hibernate 在插入时生成（@CreationTimestamp），<b>不依赖数据库默认值</b>。
     * 原因：spring.jpa.hibernate.ddl-auto=update 自动建表时不会应用
     * DEFAULT CURRENT_TIMESTAMP，若依赖数据库默认值则该字段永远为 NULL。
     */
    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    /**
     * 最后更新时间
     * <p>
     * 由 Hibernate 在每次更新时刷新（@UpdateTimestamp），
     * 同理不依赖数据库的 ON UPDATE CURRENT_TIMESTAMP。
     */
    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    /**
     * 乐观锁版本号
     * <p>
     * <b>为什么车辆必须有版本号</b>：车辆状态是「租借」与「维修」两个模块共同
     * 争抢的资源，判断依据与写入之间存在时间窗。两个并发请求（把同一辆车租出去 /
     * 送修）可能都读到 status=0，都判定「允许」，最终后写者覆盖先写者 ——
     * 结果是一辆车同时挂着租借单与维修单，而车辆状态只反映了其中一方。
     * <p>
     * 加上本字段后，Hibernate 在 UPDATE 时附加 {@code where version = 读到的值}，
     * 后写者更新行数为 0 并抛 {@code ObjectOptimisticLockingFailureException}，
     * 由 GlobalExceptionHandler 转成友好提示，从机制上杜绝「同一辆车被重复占用」。
     * <p>
     * 注意：乐观锁只在「同一事务内更新、且事务提交前触发 flush」时生效，
     * 因此 Service 层的状态流转一律用 {@code saveAndFlush} 而非 {@code save}，
     * 让冲突在业务代码内立刻暴露，而不是拖到事务提交时才炸（那时异常已脱离业务语义）。
     * <p>
     * <b>为什么要写 DEFAULT 0</b>：不加默认值时，本列在 STRICT_TRANS_TABLES 下会
     * 拒绝任何未指定该列的 INSERT —— db/*.sql 参考脚本、数据修复语句、
     * 以及测试脚本里的裸 SQL 会全部报
     * 「Field 'version' doesn't have a default value」。
     * 乐观锁的代价绝不能是「让手工 SQL 失效」。
     * 注：Hibernate 插入时会显式写入 0，不依赖该默认值；
     * 它只为「不经 Hibernate 的写入」兜底。
     */
    @Version
    @Column(name = "version", nullable = false,
            columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private Long version;
}
