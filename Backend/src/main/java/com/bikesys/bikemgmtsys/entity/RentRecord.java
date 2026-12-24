package com.bikesys.bikemgmtsys.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 租借记录实体类
 * 对应数据库表 rent_record，字段与 rent.sql 建表脚本一一对应
 * <p>
 * 与 {@link Member} / {@link Bike} 的关系：本表只存 member_id / bike_id 外键值，
 * 不做 JPA 关联对象映射，与项目既有风格（Bike.typeId、RepairRecord.bikeId）保持一致；
 * 列表展示所需的「会员姓名 / 手机号 / 车辆编号 / 类型名称」由 Service 层批量装配进 DTO。
 * <p>
 * 计费口径（与设置页 system_config 的配置项联动）：
 * <ul>
 *   <li>租金 = 向上取整小时数 × {@code rent.price.per.hour}</li>
 *   <li>押金 = {@code rent.deposit.standard}（按「全额退还模式」：归还即释放）</li>
 *   <li>逾期费 = 逾期向上取整小时数 × {@code rent.overdue.rate}
 *       （逾期不超过 {@code rent.overdue.grace.minutes} 分钟则不计费）</li>
 *   <li>最长租借时长 = {@code rent.max.duration.hours}</li>
 * </ul>
 */
@Entity
@Table(name = "rent_record")
@Data
public class RentRecord {

    // ==================================================================
    // 状态常量
    // ==================================================================

    /** 租借中：车辆已被占用，尚未归还，可执行归还/续租/取消 */
    public static final int STATUS_RENTING = 0;

    /** 已归还：已结算，费用与退款均已入账，是历史留档 */
    public static final int STATUS_RETURNED = 1;

    /** 已取消：误操作或会员临时变卦，不产生任何费用，押金已全额退还 */
    public static final int STATUS_CANCELED = 2;

    // ==================================================================
    // 字段
    // ==================================================================

    /**
     * 租借记录ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 租借单号（如 J20240925001）
     * 非空、唯一，由 Service 层按「J + 租借日期 + 3位序号」生成
     */
    @Column(name = "rent_no", nullable = false, unique = true)
    private String rentNo;

    /**
     * 租借会员ID
     * 非空，关联 member 表 id（此处仅存外键值，不做关联对象）
     */
    @Column(name = "member_id", nullable = false)
    private Long memberId;

    /**
     * 租借车辆ID
     * 非空，关联 bike 表 id（此处仅存外键值，不做关联对象）
     */
    @Column(name = "bike_id", nullable = false)
    private Long bikeId;

    /**
     * 起租时间
     * 用 LocalDateTime 而非 LocalDate：按小时计费需要时间精度
     */
    @Column(name = "rent_time", nullable = false)
    private LocalDateTime rentTime;

    /**
     * 应归还时间 = 起租时间 + 租借时长
     * 逾期判定以此为基准，续租会向后顺延
     */
    @Column(name = "due_time", nullable = false)
    private LocalDateTime dueTime;

    /**
     * 实际归还时间
     * 租借中为空；归还时由 Service 填入系统当前时间
     */
    @Column(name = "return_time")
    private LocalDateTime returnTime;

    /**
     * 计费时长（小时，向上取整）
     * 归还时结算后写入；租借中为空（此时按「计划时长」展示，不落库）
     */
    @Column(name = "rent_hours")
    private Integer rentHours;

    /**
     * 租金（元）= 计费时长 × 租金单价
     */
    @Column(name = "rent_fee")
    private BigDecimal rentFee;

    /**
     * 本次收取的押金（元）
     * 按「全额退还模式」：租借时收取并计入会员押金余额，
     * 归还时全额释放（从会员押金余额中扣回），逾期费从退款中抵扣
     */
    @Column(name = "deposit", nullable = false)
    private BigDecimal deposit = BigDecimal.ZERO;

    /**
     * 系统按规则计算出的逾期费（减免前）
     * <p>
     * 与 {@link #overdueFee} 的差异即「人工减免」的金额。
     * 单独留一列而不是直接覆盖，是为了让审计能看见原始应缴金额，
     * 否则减免操作就变成了无声的账目篡改。
     */
    @Column(name = "original_overdue_fee")
    private BigDecimal originalOverdueFee;

    /**
     * 实际收取的逾期费（元）
     * 默认等于 originalOverdueFee，人工减免时低于该值
     */
    @Column(name = "overdue_fee")
    private BigDecimal overdueFee;

    /**
     * 逾期费减免原因
     * 有减免时必须填写，作为操作留痕
     */
    @Column(name = "waive_reason")
    private String waiveReason;

    /**
     * 实退押金（元）
     * = 押金 - 实际逾期费，不足则为 0（不足部分由会员另行补缴）
     */
    @Column(name = "refund_deposit")
    private BigDecimal refundDeposit;

    /**
     * 续租次数
     * 用于观察「反复续租」的会员，也便于排查异常占用
     */
    @Column(name = "extend_count", nullable = false)
    private Integer extendCount = 0;

    /**
     * 租借状态
     * 0=租借中（可归还/续租/取消） 1=已归还 2=已取消
     */
    @Column(name = "status", nullable = false)
    private Integer status = STATUS_RENTING;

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

    // ==================================================================
    // 便捷判定
    // ==================================================================

    /**
     * 是否为「进行中」的租借
     * 只有进行中的记录才允许归还 / 续租 / 取消
     *
     * @return true=租借中
     */
    public boolean isRenting() {
        return status != null && status == STATUS_RENTING;
    }
}
