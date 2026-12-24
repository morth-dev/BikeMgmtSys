-- ============================================================
-- 电动自行车物联网监控系统 —— 用户登录注册建表脚本 (user.sql)
-- ============================================================
-- 用途：创建登录/注册功能所需的数据库和用户表，用于存储用户名和密码
--
-- 说明：
--   1. 数据库名、用户名/密码需与后端配置文件保持一致：
--      Backend/src/main/resources/application.yaml
--        url:      jdbc:mysql://localhost:3306/bike_mgmt_sys
--        username: root
--        password: root
--   2. 表结构（users）与后端实体类完全对应：
--      entity/User.java  ->  @Table(name = "users")
--        id         Long          主键，自增长
--        username   String        非空、唯一
--        password   String        非空（存 BCrypt 哈希值，不是明文）
--        real_name  String        真实姓名（可空）
--        phone      String        联系电话（可空）
--        role       String        角色 ADMIN/STAFF，默认 STAFF
--        status     Integer       状态 1=启用 0=禁用，默认启用
--        created_at / updated_at  时间戳，由数据库自动维护
--   3. 表名使用 users 而非 user，是为了避免与 MySQL
--      系统库 mysql.user 系统表混淆。
--   4. 会员（租车客户）不在本表，见 member.sql。
--
-- 执行方式（任选一种）：
--   ① MySQL 命令行：
--        mysql -uroot -proot < user.sql
--   ② Navicat / DataGrip：直接打开本文件并运行
--   ③ 登录 MySQL 后执行 source 文件路径;
--
-- 注意：该库表也可由 JPA(hibernate.ddl-auto: update)自动创建，
--       本脚本用于手动建库建表，二者结果一致。
-- ============================================================

-- 1. 创建数据库（若不存在）
CREATE DATABASE IF NOT EXISTS bike_mgmt_sys
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE bike_mgmt_sys;

-- 2. 创建用户表（若不存在）
--    存储后台操作人员的账号，用于前端登录、注册
--    注意：本表是「系统用户」（能登录后台的管理员/员工），
--          租车客户是另一张表 member，见 member.sql
CREATE TABLE IF NOT EXISTS `users`
(
    `id`         BIGINT       NOT NULL AUTO_INCREMENT COMMENT '用户ID，主键，自增',
    `username`   VARCHAR(50)  NOT NULL                COMMENT '用户名，登录账号，不允许为空',
    `password`   VARCHAR(255) NOT NULL                COMMENT '密码，存 BCrypt 哈希值（60字符），不是明文',
    `real_name`  VARCHAR(50)  DEFAULT NULL            COMMENT '真实姓名',
    `phone`      VARCHAR(20)  DEFAULT NULL            COMMENT '联系电话',
    `role`       VARCHAR(20)  NOT NULL DEFAULT 'STAFF' COMMENT '角色：ADMIN=管理员 STAFF=普通员工',
    `status`     TINYINT      NOT NULL DEFAULT 1      COMMENT '状态：1=启用 0=禁用（禁用后禁止登录）',
    `created_at` TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间，数据库自动生成',
    `updated_at` TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间，数据库自动维护',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='系统用户表（后台登录）';

-- ============================================================
-- 2.1 若 users 表是早期版本（只有 id/username/password）建的，
--     执行下面的语句补上新增列。
--     说明：后端 hibernate.ddl-auto=update 也会自动补列，
--     但自动补列不会带 DEFAULT，老行会被填 NULL，
--     对 NOT NULL 列会失败。手工执行更可控。
--     若列已存在会报 1060 Duplicate column name，忽略即可。
-- ============================================================
-- ALTER TABLE `users`
--     ADD COLUMN `real_name`  VARCHAR(50)  DEFAULT NULL            COMMENT '真实姓名',
--     ADD COLUMN `phone`      VARCHAR(20)  DEFAULT NULL            COMMENT '联系电话',
--     ADD COLUMN `role`       VARCHAR(20)  NOT NULL DEFAULT 'STAFF' COMMENT '角色：ADMIN/STAFF',
--     ADD COLUMN `status`     TINYINT      NOT NULL DEFAULT 1      COMMENT '状态：1=启用 0=禁用',
--     ADD COLUMN `created_at` TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
--     ADD COLUMN `updated_at` TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP;

-- 2.2 密码列扩容：BCrypt 哈希固定 60 字符，早期 VARCHAR(100) 也够用，
--     但统一到 255 为日后换算法留余量。
-- ALTER TABLE `users` MODIFY COLUMN `password` VARCHAR(255) NOT NULL COMMENT '密码，BCrypt 哈希值';

-- 2.3 把示例账号提升为管理员（仅首次初始化时执行）
-- UPDATE `users` SET `role` = 'ADMIN', `real_name` = '系统管理员' WHERE `username` = 'admin';

-- ============================================================
-- 3.（可选）插入示例数据，便于联调登录/注册功能
--
--    【重要】密码明文问题已修复：
--    早期版本 UserService 直接把明文存库，下列示例数据也是如此。
--    现改为 BCrypt 哈希存储。
--
--    但为了让本脚本仍“开箱可用”，下面继续插入明文 '123456'：
--    登录时 UserService 会识别出这不是 BCrypt 哈希，按明文比对，
--    并在比对成功后**自动把库里的值升级为 BCrypt 哈希**。
--    因此无需手工算哈希，也无需重置密码，登录一次即完成迁移。
--
--    若要直接插入哈希值（跳过透明升级），可用：
--      INSERT INTO users (username, password)
--      VALUES ('admin', '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy');
--    （该哈希对应明文 123456）
-- ============================================================
INSERT INTO `users` (`username`, `password`, `real_name`, `role`)
VALUES ('admin', '123456', '系统管理员', 'ADMIN'),
       ('test', '123456', '测试员工', 'STAFF');

-- 4.（可选）常用查询，登录校验时可参考
-- SELECT * FROM users WHERE username = 'admin';
-- SELECT id, username, real_name, role, status FROM users;
-- 角色分布：SELECT role, COUNT(*) FROM users GROUP BY role;
-- 至少保留一名启用管理员（防止把自己锁在门外）的校验参考：
--   SELECT COUNT(*) FROM users WHERE role = 'ADMIN' AND status = 1;
