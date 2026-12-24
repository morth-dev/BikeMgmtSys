-- ============================================================
-- 电动自行车物联网监控系统 —— 会员表建表脚本 (member.sql)
-- ============================================================
-- 归属模块：用户管理 → 会员管理（前端 user/member）
--
-- 【重要】会员 ≠ 系统用户
--   users  表 = 系统用户：能登录后台的操作人员（管理员 / 员工）
--   member 表 = 会员：租车的客户，不登录后台，只被员工登记与查询
--   两者是不同的人，故分表存储。
--   之所以不合成一张表加个「角色」字段：两者的业务属性差异很大，
--   系统用户关心 角色/启用状态，会员关心 押金/等级/累计消费/入会日期，
--   混在一起会产生大量对所存不匹配的空列。
--
-- 与租借模块的关系：
--   rent_record.member_id 外键指向本表 id
--   归还结算时累加 total_spent 并据此重新评定 level
--
-- 执行方式（任选一种）：
--   ① MySQL 命令行：mysql -uroot -proot < member.sql
--   ② Navicat / DataGrip：直接打开本文件并运行
--   ③ 也可由 JPA(hibernate.ddl-auto: update) 自动创建，二者结果一致
-- ============================================================

USE bike_mgmt_sys;

-- ============================================================
-- 1. 会员表
-- ============================================================
CREATE TABLE IF NOT EXISTS `member`
(
    `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '会员ID，主键，自增',
    `name`        VARCHAR(50)   NOT NULL                COMMENT '会员姓名',
    `phone`       VARCHAR(20)   NOT NULL                COMMENT '手机号，会员唯一业务标识，前台主要查找入口',
    `id_card`     VARCHAR(20)   DEFAULT NULL            COMMENT '身份证号，可空；MySQL 唯一索引允许多个 NULL，故未登记不受约束',
    `gender`      TINYINT       NOT NULL DEFAULT 0      COMMENT '性别：0=未知 1=男 2=女',
    `deposit`     DECIMAL(10,2) NOT NULL DEFAULT 0.00   COMMENT '押金余额(元)，由租借模块收退驱动，不可手改',
    `level`       VARCHAR(20)   NOT NULL DEFAULT 'NORMAL' COMMENT '等级：NORMAL=普通 SILVER=银卡 GOLD=金卡，由累计消费自动评定',
    `total_spent` DECIMAL(12,2) NOT NULL DEFAULT 0.00   COMMENT '累计消费(元)，由租借归还结算累加',
    `status`      TINYINT       NOT NULL DEFAULT 1      COMMENT '状态：1=正常 0=停用（失信/欠费，禁止租车但保留历史）',
    `join_date`   DATE          NOT NULL                COMMENT '入会日期',
    `remark`      VARCHAR(255)  DEFAULT NULL            COMMENT '备注',
    `created_at`  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，数据库自动生成',
    `updated_at`  TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间，数据库自动维护',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_member_phone` (`phone`),
    UNIQUE KEY `uk_member_id_card` (`id_card`),
    KEY `idx_member_name` (`name`),
    KEY `idx_member_status` (`status`),
    KEY `idx_member_level` (`level`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='会员表（租车客户）';

-- ============================================================
-- 2.（可选）示例数据，便于联调
--    注意：deposit / total_spent / level 三项刻意保持初始值，
--    因为它们是租借业务的结算结果，手工填数会让统计报表口径失真。
-- ============================================================
INSERT INTO `member` (`name`, `phone`, `id_card`, `gender`, `join_date`, `remark`)
VALUES ('张伟', '13800138001', '110101199001011234', 1, '2024-01-15', '老客户，常租通勤车'),
       ('李娜', '13900139002', '110101199203055678', 2, '2024-03-20', '偏好山地车'),
       ('王强', '13700137003', NULL, 1, '2024-06-01', '新会员，未登记身份证');

-- ============================================================
-- 3.（可选）常用查询，联调时可参考
-- ============================================================
-- 按手机号找会员（前台最常见操作）：
--   SELECT * FROM member WHERE phone = '13800138001';
--
-- 关键字模糊找会员（姓名/手机号/身份证号）：
--   SELECT * FROM member WHERE name LIKE '%张%' OR phone LIKE '%张%' OR id_card LIKE '%张%';
--
-- 等级分布：
--   SELECT level, COUNT(*) FROM member GROUP BY level;
--
-- 统计条数据：
--   SELECT COUNT(*) AS total,
--          SUM(status = 1) AS normal,
--          SUM(status = 0) AS disabled,
--          SUM(level = 'GOLD') AS gold,
--          SUM(level = 'SILVER') AS silver,
--          SUM(level = 'NORMAL') AS normal_level
--   FROM member;
--
-- 等级评定标准（与 MemberService.evaluateLevel 一致，后续接入 system_config 后可从配置读取）：
--   普通会员 NORMAL  total_spent <  500
--   银卡会员 SILVER  total_spent >= 500
--   金卡会员 GOLD    total_spent >= 1000
