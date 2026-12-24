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

import java.time.LocalDateTime;

/**
 * 系统配置实体类
 * 对应数据库表 system_config
 * <p>
 * 设计定位：一张「键值 + 元数据」的配置表，存放**会被业务代码实时读取**的参数
 * （租金费率、押金标准、逾期费率、会员等级门槛等）。
 * <p>
 * 为什么不直接把费率写死在代码里？
 * 因为费率是**运营参数**而非逻辑：调价、搞活动、改会员门槛都不应该改代码重新发版。
 * 但也不能不校验就存 —— 一个 "abc" 或负数的费率会让租借模块在算钱时炸掉，
 * 因此每条配置都带 {@code valueType}，写入时按类型强校验（见 SystemConfigService）。
 * <p>
 * 与业务代码的契约：业务代码**不要**自己解析 configValue 字符串，
 * 一律通过 {@code SystemConfigService.getDecimal/getInt/...} 读取，
 * 这样类型转换与异常兜底只有一处，改起来不会漏。
 */
@Entity
@Table(name = "system_config")
@Data
public class SystemConfig {

    // ==================================================================
    // 配置键常量
    // ------------------------------------------------------------------
    // 键名集中定义在此，避免业务代码里散落字符串字面量 —— 拼错一个字符
    // 不会编译报错，只会在运行时静默取到默认值，是最难查的一类 bug。
    // ==================================================================

    /** 租金单价（元/小时） */
    public static final String KEY_RENT_PRICE_PER_HOUR = "rent.price.per.hour";

    /** 押金标准（元） */
    public static final String KEY_RENT_DEPOSIT = "rent.deposit.standard";

    /** 逾期费率（元/小时） */
    public static final String KEY_RENT_OVERDUE_RATE = "rent.overdue.rate";

    /** 逾期判定宽限（分钟）：超过应还时间多少分钟后才开始计逾期费 */
    public static final String KEY_RENT_OVERDUE_GRACE = "rent.overdue.grace.minutes";

    /** 单次最长租借时长（小时） */
    public static final String KEY_RENT_MAX_HOURS = "rent.max.duration.hours";

    /** 银卡会员累计消费门槛（元） */
    public static final String KEY_MEMBER_SILVER_THRESHOLD = "member.level.silver.threshold";

    /** 金卡会员累计消费门槛（元） */
    public static final String KEY_MEMBER_GOLD_THRESHOLD = "member.level.gold.threshold";

    /** 会员等级门槛的默认兜底值（与 MemberService 保持一致的业务默认） */
    public static final java.math.BigDecimal DEFAULT_SILVER_THRESHOLD = new java.math.BigDecimal("500.00");
    public static final java.math.BigDecimal DEFAULT_GOLD_THRESHOLD = new java.math.BigDecimal("1000.00");

    // ==================================================================
    // 物联网（IoT）运行期开关
    // ==================================================================
    // 【重要】这里只放「业务开关」，不放 MQTT 连接参数。
    //   连接参数（broker 地址、用户名、密码、CA 证书）必须放
    //   application-local.yaml，原因有二：
    //     1. 它们在应用启动、建立连接时就需要，早于 SystemConfigService 可用；
    //     2. MQTT 密码属于凭证，不应以明文形式存进业务数据库。
    //   详见 docs/物联网接入方案.md §6.4。
    //
    //   所有开关的默认值都是「关闭 / 保守」，保证升级后行为与升级前完全一致，
    //   即「不接设备也能照常跑」，需要时再逐项打开。
    // ==================================================================

    /** 物联网总开关：false 时完全忽略设备上报，一键降级回纯人工模式 */
    public static final String KEY_IOT_ENABLED = "iot.enabled";

    /** 心跳超时阈值（秒）：超过该时长未收到上报即判定设备离线 */
    public static final String KEY_IOT_OFFLINE_THRESHOLD = "iot.offline.threshold.seconds";

    /** 期望上报间隔（秒）：仅用于界面文案与流量核算，不参与校验 */
    public static final String KEY_IOT_TELEMETRY_INTERVAL = "iot.telemetry.interval.seconds";

    /**
     * 关锁自动归还开关
     * <p>
     * <b>上线初期务必保持 false</b>：它会让「关锁」直接触发计费结算与押金退还，
     * 属于会动钱的动作。必须先人工观察一段时间的上报准确度（是否误报关锁、
     * 是否丢包导致状态错乱）后，确认可靠再打开。
     */
    public static final String KEY_IOT_AUTO_RETURN_ENABLED = "iot.auto.return.enabled";

    /**
     * 设备离线时是否禁止办理租借
     * <p>
     * 默认 false（不禁止）：避免设备故障导致业务停摆。
     * 打开后，离线车辆无法被租出，可杜绝「骑走却断网的车被重复租出」。
     */
    public static final String KEY_IOT_OFFLINE_BLOCK_RENT = "iot.offline.block.rent";

    /** 默认心跳超时阈值（秒）：5 分钟 */
    public static final int DEFAULT_IOT_OFFLINE_THRESHOLD = 300;

    /** 默认期望上报间隔（秒）：方案 §7.5 核定的安全间隔 */
    public static final int DEFAULT_IOT_TELEMETRY_INTERVAL = 30;

    // ==================================================================
    // 值类型常量
    // ==================================================================

    /** 值类型：字符串 */
    public static final String TYPE_STRING = "STRING";

    /** 值类型：整数 */
    public static final String TYPE_INT = "INT";

    /** 值类型：小数（金额、费率一律用它，不用 double） */
    public static final String TYPE_DECIMAL = "DECIMAL";

    /** 值类型：布尔（存 "true"/"false"） */
    public static final String TYPE_BOOLEAN = "BOOLEAN";

    /**
     * 配置ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 配置键（如 rent.price.per.hour）
     * 非空、唯一。业务代码用它取值。
     */
    @Column(name = "config_key", nullable = false, unique = true, length = 100)
    private String configKey;

    /**
     * 配置值
     * 统一以字符串存储，按 valueType 解释 —— 这样一张表能装下所有类型，
     * 且新增配置项不需要改表结构。
     */
    @Column(name = "config_value", nullable = false, length = 500)
    private String configValue;

    /**
     * 配置名称（中文，如 租金单价）
     * 面向界面的可读名称。
     */
    @Column(name = "config_name", nullable = false, length = 100)
    private String configName;

    /**
     * 配置分组（如 计费规则 / 会员等级）
     * 用于设置页分区展示。列名用 config_group 而非 group —— group 是 MySQL 保留字。
     */
    @Column(name = "config_group", nullable = false, length = 50)
    private String configGroup;

    /**
     * 值类型
     * STRING / INT / DECIMAL / BOOLEAN，决定写入时的校验规则与界面控件形态。
     */
    @Column(name = "value_type", nullable = false, length = 20)
    private String valueType;

    /**
     * 单位（如 元/小时、元、分钟）
     * 纯展示用，让「5」这个数字有意义。
     */
    @Column(name = "unit", length = 20)
    private String unit;

    /**
     * 出厂默认值
     * 「恢复默认」按钮读它；同时是启动自愈时的填充值。
     */
    @Column(name = "default_value", length = 500)
    private String defaultValue;

    /**
     * 是否内置配置
     * <p>
     * true  = 业务代码依赖它（如租金单价），**值可改但不可删除** ——
     *         删掉会让租借模块取不到配置，属于自毁操作。
     * false = 用户自己加的自定义配置，可自由增删。
     */
    @Column(name = "built_in", nullable = false,
            columnDefinition = "TINYINT NOT NULL DEFAULT 0")
    private Boolean builtIn = false;

    /**
     * 排序序号
     * 设置页按此升序展示，让相关配置排在一起。
     */
    @Column(name = "sort_order", nullable = false,
            columnDefinition = "INT NOT NULL DEFAULT 0")
    private Integer sortOrder = 0;

    /**
     * 备注（说明该配置的影响范围）
     */
    @Column(name = "remark", length = 255)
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
