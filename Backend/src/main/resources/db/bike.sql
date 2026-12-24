-- ============================================================
-- 电动自行车物联网监控系统 —— 车辆管理建表脚本 (bike.sql)
-- ============================================================
-- 用途：创建车辆类型表(bike_type)与车辆表(bike)，
--       对应前端“车辆入库/车辆列表(bike/list)”、
--       “车辆类型管理(bike/type)”、以及工作台的车辆统计。
--
-- 说明：
--   1. 数据库名、用户名/密码需与后端配置文件保持一致：
--      Backend/src/main/resources/application.yaml
--        url:      jdbc:mysql://localhost:3306/bike_mgmt_sys
--        username: root
--        password: root
--   2. 车辆“类型”独立成表 bike_type（bike.type_id 外键关联），
--      方便前端做类型维护与按类型统计；类型名称唯一。
--   3. 车辆状态 status 使用 TINYINT 数字枚举，含义统一如下，
--      前端展示与后端枚举需与本脚本保持一致：
--        0 = 空闲/可租    1 = 已租出
--        2 = 维修中       3 = 已报废
--   4. 表结构供后端实体类参考映射（与 user.sql 的 users 表同理），
--      实际建表也可由 JPA(hibernate.ddl-auto: update)自动完成。
--
-- 执行方式（任选一种）：
--   ① MySQL 命令行：  mysql -uroot -proot < bike.sql
--   ② Navicat / DataGrip：直接打开本文件并运行
--   ③ 登录 MySQL 后执行 source 文件路径;
-- ============================================================

-- 1. 创建数据库（若不存在）
CREATE DATABASE IF NOT EXISTS bike_mgmt_sys
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE bike_mgmt_sys;

-- ============================================================
-- 2. 车辆类型表 bike_type
--    id     类型ID（主键，自增）
--    name   类型名称（如 山地车/公路车/共享单车），唯一
--    remark 备注
-- ============================================================
CREATE TABLE IF NOT EXISTS `bike_type`
(
    `id`     BIGINT       NOT NULL AUTO_INCREMENT COMMENT '类型ID，主键，自增',
    `name`   VARCHAR(50)  NOT NULL                COMMENT '类型名称，不允许为空',
    `remark` VARCHAR(255)          DEFAULT NULL    COMMENT '备注',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_type_name` (`name`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='车辆类型表';

-- ============================================================
-- 3. 车辆表 bike
--    id            车辆ID（主键，自增）
--    bike_no       车辆编号（如 B20240001），唯一，入库时生成
--    type_id       车辆类型 → bike_type.id
--    brand         品牌（如 捷安特/永久/凤凰）
--    status        状态（0空闲可租 / 1已租出 / 2维修中 / 3已报废）
--    location      当前停放位置（如 1号停车点）
--    purchase_date 入库/购买日期
--    remark        备注（可记录车况、颜色等）
--    created_at    记录创建时间
--    updated_at    记录最后更新时间（状态流转时自动刷新）
--    version       乐观锁版本号（并发占用同一辆车时防止互相覆盖）
-- ============================================================
CREATE TABLE IF NOT EXISTS `bike`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '车辆ID，主键，自增',
    `bike_no`       VARCHAR(50)  NOT NULL                COMMENT '车辆编号，不允许为空',
    `type_id`       BIGINT       NOT NULL                COMMENT '车辆类型ID，关联bike_type.id',
    `brand`         VARCHAR(50)           DEFAULT NULL    COMMENT '品牌',
    `status`        TINYINT      NOT NULL DEFAULT 0     COMMENT '状态：0空闲可租 1已租出 2维修中 3已报废',
    `location`      VARCHAR(100)          DEFAULT NULL    COMMENT '当前停放位置',
    `purchase_date` DATE                  DEFAULT NULL    COMMENT '入库/购买日期',
    `remark`        VARCHAR(255)          DEFAULT NULL    COMMENT '备注',

    -- ========================================================
    -- 物联网（IoT）接入新增列（见 docs/物联网接入方案.md §2.2）
    --
    -- 【为什么全部可空】
    --   1. 存量车辆没有设备，NULL 才能表达这个事实
    --      （用 0 会被误读为「设备离线」，语义不同）；
    --   2. NOT NULL 且无默认值的列会让所有裸 INSERT 在
    --      STRICT_TRANS_TABLES 下直接报错 —— 这条坑本项目已真实踩过一次
    --      （乐观锁 version 列曾导致 statistics-e2e.py 的 29 项断言集体失败）。
    --
    -- 【绑定关系的权威来源是 device.bike_id，不是本表的 device_id】
    --   本列只是为查询性能做的反规范化镜像，必须与 device.bike_id
    --   在同一事务内一起写（由 DeviceService 负责）。
    -- ========================================================
    `device_id`      BIGINT                DEFAULT NULL    COMMENT '绑定的物联网设备ID（镜像列，权威在 device.bike_id）',
    `iot_online`     TINYINT               DEFAULT NULL    COMMENT '设备在线：0离线 1在线 NULL未装设备（三态，勿与业务状态混淆）',
    `battery`        TINYINT               DEFAULT NULL    COMMENT '设备电量百分比 0~100',
    `lat`            DECIMAL(10, 7)        DEFAULT NULL    COMMENT '最近上报纬度',
    `lng`            DECIMAL(10, 7)        DEFAULT NULL    COMMENT '最近上报经度',
    `last_online_at` DATETIME              DEFAULT NULL    COMMENT '最后收到该车设备上报的时间（服务端时钟，展示坐标时必须一并展示）',

    `created_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',

    -- 乐观锁版本号：租借与维修两个模块会争抢同一辆车的占用权，
    -- 加上本列后 Hibernate 在 UPDATE 时会附带 where version = 读到的值，
    -- 后写者更新行数为 0 并抛异常，从而避免「同一辆车同时被租出与送修」。
    -- 必须带 DEFAULT 0：否则 STRICT_TRANS_TABLES 下会拒绝任何未指定本列的
    -- 裸 INSERT（参考脚本、数据修复语句、测试脚本都会报错）。
    `version`       BIGINT       NOT NULL DEFAULT 0     COMMENT '乐观锁版本号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_bike_no` (`bike_no`),
    KEY `idx_type_id` (`type_id`),
    KEY `idx_status` (`status`),
    -- 车辆列表页会按「是否装了设备」筛选择，故为 device_id 建索引
    KEY `idx_device_id` (`device_id`),
    CONSTRAINT `fk_bike_type` FOREIGN KEY (`type_id`) REFERENCES `bike_type` (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='自行车信息表';

-- ============================================================
-- 4. 示例数据（便于联调）
-- ============================================================
INSERT INTO `bike_type` (`name`, `remark`)
VALUES ('山地车', '适合越野、颠簸路段'),
       ('公路车', '适合平整路面竞速'),
       ('共享单车', '随租随还'),
       ('儿童车', '儿童骑行使用');

INSERT INTO `bike` (`bike_no`, `type_id`, `brand`, `status`, `location`, `purchase_date`, `remark`)
VALUES ('B20240001', 1, '捷安特', 0, '1号停车点', '2024-03-01', '九成新'),
       ('B20240002', 1, '捷安特', 1, NULL,         '2024-03-01', '已租出'),
       ('B20240003', 2, '美利达', 0, '2号停车点', '2024-05-12', NULL),
       ('B20240004', 3, '永久',   2, '维修区',    '2024-06-20', '车胎漏气待修'),
       ('B20240005', 4, '凤凰',   0, '3号停车点', '2024-07-08', NULL);

-- ============================================================
-- 5. 常用查询参考
-- ============================================================
-- 全部车辆（连出类型名）
-- SELECT b.id, b.bike_no, t.name AS type_name, b.brand, b.status, b.location
--   FROM bike b LEFT JOIN bike_type t ON b.type_id = t.id;
--
-- 按类型统计车辆数
-- SELECT t.name, COUNT(b.id) AS total FROM bike_type t
--   LEFT JOIN bike b ON b.type_id = t.id GROUP BY t.id, t.name;
--
-- 车辆总数 / 可租车辆数（工作台统计卡片）
-- SELECT COUNT(*) FROM bike;
-- SELECT COUNT(*) FROM bike WHERE status = 0;
