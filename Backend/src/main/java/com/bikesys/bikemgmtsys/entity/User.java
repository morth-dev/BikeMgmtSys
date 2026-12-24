package com.bikesys.bikemgmtsys.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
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
 * 系统用户实体类（后台操作人员）
 * 对应数据库表 users
 * <p>
 * 重要区分：本表是「系统用户」——能登录后台的操作人员（管理员/员工）。
 * 「会员」（租车客户）是另一张表 {@link Member}，两者不共用一张表。
 * <p>
 * 之所以拆开而不是「一张表加个角色字段」，是因为两者的业务属性差异很大：
 * 系统用户关心 角色/启用状态；会员关心 押金/等级/累计消费/入会日期。
 * 混在一张表里会产生大量对所存不匹配的空列。
 */
@Entity
@Table(name = "users")
@Data
public class User {

    /** 角色：管理员（可管理用户与系统设置） */
    public static final String ROLE_ADMIN = "ADMIN";

    /** 角色：普通员工（只能操作业务数据） */
    public static final String ROLE_STAFF = "STAFF";

    /** 状态：启用，可正常登录 */
    public static final int STATUS_ENABLED = 1;

    /** 状态：禁用，禁止登录（保留数据但停用账号） */
    public static final int STATUS_DISABLED = 0;

    /**
     * 用户ID
     * 主键，自增长
     */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 用户名（登录账号）
     * 非空、唯一
     */
    @Column(nullable = false, unique = true)
    private String username;

    /**
     * 密码
     * <p>
     * 存的是 BCrypt 哈希值（60 字符），不是明文。
     * <p>
     * 标注 WRITE_ONLY：允许登录/注册接口从请求体反序列化出密码，
     * 但绝不在响应 JSON 里序列化出去 —— 防止登录接口把密码回传给前端
     * （前端会把返回结果存进 localStorage，等于密码长期驻留在浏览器里）。
     */
    @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
    @Column(nullable = false)
    private String password;

    /**
     * 真实姓名
     */
    @Column(name = "real_name")
    private String realName;

    /**
     * 联系电话
     */
    @Column(name = "phone")
    private String phone;

    /**
     * 角色
     * ADMIN=管理员 STAFF=普通员工
     * <p>
     * 用 columnDefinition 显式带出 DEFAULT：这样 Hibernate 对已有数据的表
     * 执行 ADD COLUMN 时，老行会被填成 'STAFF' 而不是报 NULL 约束错误。
     */
    @Column(name = "role", nullable = false,
            columnDefinition = "VARCHAR(20) NOT NULL DEFAULT 'STAFF'")
    private String role = ROLE_STAFF;

    /**
     * 状态
     * 1=启用 0=禁用
     */
    @Column(name = "status", nullable = false,
            columnDefinition = "TINYINT NOT NULL DEFAULT 1")
    private Integer status = STATUS_ENABLED;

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
