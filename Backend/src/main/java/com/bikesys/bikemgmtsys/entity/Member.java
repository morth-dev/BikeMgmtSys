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
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 会员实体类（租车客户）
 * 对应数据库表 member
 * <p>
 * 与 {@link User} 的关系：两者是**不同的人**。
 * - User  = 系统用户，能登录后台的操作人员（管理员 / 员工）
 * - Member = 会员，租车的客户，不登录后台，只被员工登记和查询
 * <p>
 * 与 {@link Bike} 的关系：会员通过维修/租借模块被引用，
 * 租借表 rent_record.member_id 外键指向本表 id。
 */
@Entity
@Table(name = "member")
@Data
public class Member {

    /** 等级：普通会员 */
    public static final String LEVEL_NORMAL = "NORMAL";

    /** 等级：银卡会员 */
    public static final String LEVEL_SILVER = "SILVER";

    /** 等级：金卡会员 */
    public static final String LEVEL_GOLD = "GOLD";

    /** 状态：正常，可租车 */
    public static final int STATUS_NORMAL = 1;

    /** 状态：停用（如失信/欠费），禁止租车但保留历史记录 */
    public static final int STATUS_DISABLED = 0;

    /** 性别：未知 */
    public static final int GENDER_UNKNOWN = 0;

    /** 性别：男 */
    public static final int GENDER_MALE = 1;

    /** 性别：女 */
    public static final int GENDER_FEMALE = 2;

    /**
     * 会员ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 会员姓名
     * 非空
     */
    @Column(name = "name", nullable = false)
    private String name;

    /**
     * 手机号
     * 非空、唯一。手机号是会员的主要查找入口（前台凭手机号找会员）。
     */
    @Column(name = "phone", nullable = false, unique = true)
    private String phone;

    /**
     * 身份证号
     * 可空、唯一（MySQL 唯一索引允许多个 NULL，故未登记时不受约束）。
     */
    @Column(name = "id_card", unique = true)
    private String idCard;

    /**
     * 性别
     * 0=未知 1=男 2=女
     */
    @Column(name = "gender", nullable = false,
            columnDefinition = "TINYINT NOT NULL DEFAULT 0")
    private Integer gender = GENDER_UNKNOWN;

    /**
     * 押金余额（元）
     * 用 BigDecimal 而非 double，避免金额精度误差。
     */
    @Column(name = "deposit", nullable = false,
            columnDefinition = "DECIMAL(10,2) NOT NULL DEFAULT 0.00")
    private BigDecimal deposit = BigDecimal.ZERO;

    /**
     * 会员等级
     * NORMAL=普通 SILVER=银卡 GOLD=金卡
     */
    @Column(name = "level", nullable = false,
            columnDefinition = "VARCHAR(20) NOT NULL DEFAULT 'NORMAL'")
    private String level = LEVEL_NORMAL;

    /**
     * 累计消费金额（元）
     * 由租借模块在归还结算时累加，用于会员等级评定。
     */
    @Column(name = "total_spent", nullable = false,
            columnDefinition = "DECIMAL(12,2) NOT NULL DEFAULT 0.00")
    private BigDecimal totalSpent = BigDecimal.ZERO;

    /**
     * 状态
     * 1=正常 0=停用
     */
    @Column(name = "status", nullable = false,
            columnDefinition = "TINYINT NOT NULL DEFAULT 1")
    private Integer status = STATUS_NORMAL;

    /**
     * 入会日期
     */
    @Column(name = "join_date", nullable = false)
    private LocalDate joinDate;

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
}
