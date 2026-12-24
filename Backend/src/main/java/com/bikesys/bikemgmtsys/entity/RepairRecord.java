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
 * 维修保养记录实体类
 * 对应数据库表 repair_record，字段与 repair.sql 建表脚本一一对应
 * <p>
 * 与 {@link Bike} 的关系：本表只存 bike_id 外键值，不做 JPA 关联对象映射，
 * 与项目既有风格（Bike.typeId 同样只存外键值）保持一致；
 * 列表展示所需的「车辆编号 / 类型名称」由 Service 层批量装配进 DTO。
 */
@Entity
@Table(name = "repair_record")
@Data
public class RepairRecord {

    /**
     * 维修单ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 维修单号（如 R20240925001）
     * 非空、唯一，由 Service 层按「R + 送修日期 + 3位序号」生成
     */
    @Column(name = "repair_no", nullable = false, unique = true)
    private String repairNo;

    /**
     * 送修车辆ID
     * 非空，关联 bike 表 id（此处仅存外键值，不做关联对象）
     */
    @Column(name = "bike_id", nullable = false)
    private Long bikeId;

    /**
     * 故障/维修类型
     * 取值来自 RepairService 维护的字典（车胎故障、刹车故障、常规保养 等）
     */
    @Column(name = "fault_type", nullable = false)
    private String faultType;

    /**
     * 故障描述
     * 记录具体现象，如「后轮胎漏气，需更换内胎」
     */
    @Column(name = "description")
    private String description;

    /**
     * 送修日期
     */
    @Column(name = "report_date", nullable = false)
    private LocalDate reportDate;

    /**
     * 完成日期
     * 维修中为空；维修完成或判定报废时由 Service 填入
     */
    @Column(name = "finish_date")
    private LocalDate finishDate;

    /**
     * 维修费用（元）
     * 用 BigDecimal 而非 double，避免金额出现精度误差
     */
    @Column(name = "cost")
    private BigDecimal cost;

    /**
     * 维修人
     */
    @Column(name = "repairman")
    private String repairman;

    /**
     * 维修单状态
     * 0=维修中（进行中，可编辑/删除） 1=已完成 2=判定报废
     */
    @Column(name = "status", nullable = false)
    private Integer status = 0;

    /**
     * 备注
     */
    @Column(name = "remark")
    private String remark;

    /**
     * 创建时间
     * <p>
     * 由 Hibernate 在插入时生成（@CreationTimestamp），<b>不依赖数据库默认值</b>：
     * ddl-auto=update 自动建表不会应用 DEFAULT CURRENT_TIMESTAMP。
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
     * <b>为什么维修单也必须有版本号</b>：
     * <ol>
     *   <li>与车辆一致，防止同一张维修单被并发结单（同时「完成」与「报废」），
     *       那会让车辆状态与维修结论互相矛盾。</li>
     *   <li>维修单的「进行中唯一性」（一辆车至多一张 status=0 的单据）是
     *       Service 层「先查后插」实现的，存在检查与插入之间的时间窗；
     *       并发下两笔请求可能都通过检查。本字段配合车辆的版本号，
     *       保证至少有一方在流转车辆状态时失败并整体回滚，不会留下双单。</li>
     * </ol>
     * <b>为什么要写 DEFAULT 0</b>：同 {@link Bike#getVersion()} ——
     * 不给默认值会让 db/*.sql 参考脚本与手工修复用的裸 INSERT 全部报
     * 「Field 'version' doesn't have a default value」。
     */
    @Version
    @Column(name = "version", nullable = false,
            columnDefinition = "BIGINT NOT NULL DEFAULT 0")
    private Long version;
}
