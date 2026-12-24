-- ============================================================================
-- 物联网（IoT）接入 —— 设备接入建表脚本 (device.sql)
-- ============================================================================
-- 用途：创建物联网接入所需的 4 张表：
--         device         设备台账（设备编号/凭证/绑定车辆/在线状态/上报水位线）
--         device_shadow  设备影子（每设备一行，最后已知状态快照）
--         telemetry      遥测历史（时序，只追加，增长最快）
--         iot_event      设备事件（唯一键即幂等锚点）
--
-- 设计方案见 docs/物联网接入方案.md，代码实现见：
--   entity/       Device.java / DeviceShadow.java / Telemetry.java / IotEvent.java
--   repository/   对应的 4 个 Repository
--   service/      DeviceService.java（台账管理）、IotIngestService.java（报文流水线）
--   config/       MqttConfig.java（MQTT 连接）、IotProperties.java（连接参数）
--
-- 说明：
--   1. 本项目 application.yaml 配置了 spring.jpa.hibernate.ddl-auto=update，
--      应用启动时 Hibernate 会自动建表/加列，本脚本**仅作参考与手工排查用**。
--   2. 【重要】所有列一律留 DEFAULT NULL 或带默认值，绝不出现 NOT NULL 且无默认值。
--      原因：本项目存在大量绕过 Hibernate 的裸 SQL 写入（本目录下的脚本、
--      数据修复语句、Backend/target/ 下的 e2e 测试脚本）。在 MySQL 的
--      STRICT_TRANS_TABLES 模式下，NOT NULL 且无默认值的列会让这些裸 INSERT
--      全部报「Field 'xxx' doesn't have a default value」。
--      这个坑在本项目中已真实发生过一次（乐观锁 version 列导致
--      statistics-e2e.py 的 29 项断言集体失败），新增 IoT 字段时不要重演。
--   3. 【索引命名】MySQL 的索引名在整个数据库内必须唯一，不能只在一张表内唯一。
--      因此 telemetry 用 idx_tel_* 前缀、iot_event 用 idx_evt_* 前缀区分，
--      否则两张表都用 idx_received 会建表失败。
--
-- 执行方式（任选一种）：
--   ① MySQL 命令行：  mysql -uroot -proot < device.sql
--   ② Navicat / DataGrip：直接打开本文件并运行
--   ③ 登录 MySQL 后执行 source 文件路径;
-- ============================================================================

CREATE DATABASE IF NOT EXISTS bike_mgmt_sys
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE bike_mgmt_sys;


-- ============================================================================
-- 1. 设备台账表 device
--    id             设备ID（主键，自增）
--    device_no      设备编号（唯一；同时是 MQTT 用户名与主题寻址键）
--    secret_hash    MQTT 密码的 BCrypt 哈希（不存明文）
--    bike_id        绑定的车辆ID（唯一，可空；NULL=未绑定）
--    online         在线状态（0离线 1在线）
--    last_online_at 最后一次收到上报的时间（服务端时钟，可信）
--    last_boot_id   最近一次开机的随机会话号（识别设备重启导致的序号重置）
--    last_seq       最近一次已处理的上报序号（水位线，只增不减）
--    fw_version     固件版本
--    enabled        是否启用（1启用 0停用）
--    remark         备注
--    version        乐观锁版本号
-- ============================================================================
CREATE TABLE IF NOT EXISTS `device`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '设备ID，主键，自增',
    `device_no`      VARCHAR(64)  NOT NULL COMMENT '设备唯一编号（模组IMEI或自定义，须与MQTT用户名一致）',
    `secret_hash`    VARCHAR(100) NOT NULL COMMENT 'MQTT密码的BCrypt哈希（沿用PasswordConfig，不存明文）',
    `bike_id`        BIGINT                DEFAULT NULL COMMENT '绑定的车辆ID，NULL=未绑定',
    `online`         TINYINT      NOT NULL DEFAULT 0 COMMENT '在线状态：0离线 1在线',
    `last_online_at` DATETIME              DEFAULT NULL COMMENT '最后一次收到上报的时间（服务端时钟）',
    `last_boot_id`   VARCHAR(64)           DEFAULT NULL COMMENT '最近一次开机的随机会话号，用于识别设备重启后的序号重置',
    `last_seq`       BIGINT       NOT NULL DEFAULT 0 COMMENT '最近一次已处理的上报序号（水位线）',
    `fw_version`     VARCHAR(32)           DEFAULT NULL COMMENT '固件版本',
    `enabled`        TINYINT      NOT NULL DEFAULT 1 COMMENT '是否启用：1启用 0停用（停用后拒绝其上报）',
    `remark`         VARCHAR(255)          DEFAULT NULL COMMENT '备注',
    `created_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',

    -- 乐观锁：设备上报流水线要更新 last_seq/online，管理端同时在改绑定关系，
    -- 没有版本号时两者会互相覆盖。必须带 DEFAULT 0（理由见文件头说明）。
    `version`        BIGINT       NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',

    PRIMARY KEY (`id`),
    -- 设备编号唯一：它是 MQTT 用户名，也是主题里的寻址键，绝不能重复
    UNIQUE KEY `uk_device_no` (`device_no`),
    -- 【关键约束】一辆车最多绑一个设备。放在数据库层而不只在 Service 里判断，
    -- 因为「同一辆车被两个设备上报」会导致遥测写错车、状态互相覆盖，
    -- 属于数据层面的错误，必须由数据库兜底。
    -- 注：MySQL 的唯一索引允许多个 NULL，所以「多台设备都未绑定车辆」不会冲突。
    UNIQUE KEY `uk_bike_id` (`bike_id`),
    -- 管理端列表常按在线状态筛选（查「当前离线设备」）
    KEY `idx_online` (`online`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='物联网设备台账';


-- ============================================================================
-- 2. 设备影子表 device_shadow
--    每设备一行，保存「最后一次已知状态」的快照。
--
--    为什么需要影子表：设备随时可能离线，但系统仍需知道它离线前的最后状态
--    （例如判断是开锁还是关锁状态下失联、电量还剩多少），不可能每次去问设备。
--
--    为什么与 telemetry 分开：telemetry 是只追加的历史（会无限增长），
--    而本表严格「每设备一行」，大小有界，可放心全表扫描或与 device 直接 JOIN。
--    若把最后状态也存在历史表里，每次读取都要「按时间倒序取第一条」。
--
--    主键为什么是 device_id 而非自增 id：语义上「一个设备只有一行」，
--    用 device_id 作主键即从数据库层面保证这一点，无需额外唯一约束。
-- ============================================================================
CREATE TABLE IF NOT EXISTS `device_shadow`
(
    `device_id`   BIGINT         NOT NULL COMMENT '设备ID，主键（与device.id一致，一设备一行）',
    `reported_at` DATETIME                DEFAULT NULL COMMENT '设备上报时间（仅用于排序展示，不参与计费）',
    `received_at` DATETIME       NOT NULL COMMENT '服务端接收时间（可信时间）',
    `lock_state`  TINYINT                 DEFAULT NULL COMMENT '锁状态：0关锁 1开锁 NULL未上报',
    `battery`     TINYINT                 DEFAULT NULL COMMENT '电量百分比 0~100',
    `lat`         DECIMAL(10, 7)          DEFAULT NULL COMMENT '纬度',
    `lng`         DECIMAL(10, 7)          DEFAULT NULL COMMENT '经度',
    `speed`       DECIMAL(5, 2)           DEFAULT NULL COMMENT '速度 km/h',
    PRIMARY KEY (`device_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='设备影子（最近一次已知状态快照）';


-- ============================================================================
-- 3. 遥测历史表 telemetry（时序，只追加）
--    本表是 IoT 接入后增长最快的表：5 台车按 30 秒间隔上报，
--    一天约 1.4 万行、一年约 500 万行。因此有两条设计纪律：
--      ① 只追加、不更新 —— 也因此不需要乐观锁 version 列；
--      ② 读取必须走索引或带时间范围，绝不出现无时间约束的全表扫描。
--    方案 §9 阶段 5 会引入数据保留期与降采样，届时按 received_at 清理，
--    这也是 received_at 单独建索引的原因。
-- ============================================================================
CREATE TABLE IF NOT EXISTS `telemetry`
(
    `id`          BIGINT         NOT NULL AUTO_INCREMENT COMMENT '遥测记录ID，主键，自增',
    `device_id`   BIGINT         NOT NULL COMMENT '设备ID',
    `bike_id`     BIGINT                  DEFAULT NULL COMMENT '当时的绑定车辆ID（冗余，便于按车查轨迹且换绑不改写历史）',
    `reported_at` DATETIME                DEFAULT NULL COMMENT '设备上报时间（设备时钟不可信，仅供排序展示）',
    `received_at` DATETIME       NOT NULL COMMENT '服务端接收时间（可信时间，计费与超时判定以此为准）',
    `lock_state`  TINYINT                 DEFAULT NULL COMMENT '锁状态：0关锁 1开锁 NULL未上报',
    `battery`     TINYINT                 DEFAULT NULL COMMENT '电量百分比 0~100',
    `lat`         DECIMAL(10, 7)          DEFAULT NULL COMMENT '纬度',
    `lng`         DECIMAL(10, 7)          DEFAULT NULL COMMENT '经度',
    `speed`       DECIMAL(5, 2)           DEFAULT NULL COMMENT '速度 km/h',
    PRIMARY KEY (`id`),
    -- 主查询模式：「某设备最近一段时间的轨迹」。
    -- 复合索引最左前缀是 device_id，故「按设备查全部历史」也能用上本索引。
    KEY `idx_tel_device_received` (`device_id`, `received_at`),
    -- 为「按时间清理过期数据」与「全局时间范围统计」准备
    KEY `idx_tel_received` (`received_at`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='设备遥测历史（时序，只追加）';


-- ============================================================================
-- 4. 设备事件表 iot_event —— 同时充当【幂等锚点】
--
--    ⭐ 本表最重要的一点：uk_event_dedup (device_id, boot_id, seq) 这个唯一键。
--
--    事件主题使用 QoS1 发布，语义是「至少一次」—— 重复投递是必然发生的，
--    不是异常情况（网络抖动、ACK 丢失、客户端重连都会触发重发）。
--    而重复处理一个 LOCK_CLOSED 事件意味着二次结算、二次退还押金，是直接的资损。
--
--    因此流水线采用「先占位、后处理」：把事件的唯一键作为数据库唯一约束先插入，
--      插入成功 → 首次收到，继续走业务处理；
--      插入冲突 → 重复投递，立即丢弃，不碰任何业务数据。
--    相比「先查询是否存在，不存在再插入」，本方案依靠唯一约束在单条 SQL 内
--    原子完成，不存在「查与插之间」的竞态窗口，因此对并发重复包同样安全。
--
--    ⚠️ 实现上用的是 INSERT IGNORE 而不是 ON DUPLICATE KEY UPDATE id = id：
--    已实测 Connector/J 默认带 CLIENT_FOUND_ROWS，「无变更的 ON DUPLICATE KEY
--    UPDATE」返回的是【找到的行数(1)】而不是【变更的行数(0)】，
--    因此无法用来判断重复，会导致幂等机制形同虚设。
--    详见 IotEventRepository.tryClaimEvent 的注释与 iot-ingest-e2e.py 的验证。
-- ============================================================================
CREATE TABLE IF NOT EXISTS `iot_event`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '事件ID，主键，自增',
    `device_id`      BIGINT       NOT NULL COMMENT '设备ID',
    `bike_id`        BIGINT                DEFAULT NULL COMMENT '当时的绑定车辆ID（冗余，换绑不改写历史归属）',
    `event_type`     VARCHAR(32)  NOT NULL COMMENT '事件类型：LOCK_OPENED / LOCK_CLOSED / FAULT_* / GEO_FENCE_OUT',
    `boot_id`        VARCHAR(64)  NOT NULL COMMENT '设备本次开机的会话号',
    `seq`            BIGINT       NOT NULL COMMENT '设备上报序号（同一次开机内单调递增）',
    `reported_at`    DATETIME              DEFAULT NULL COMMENT '设备上报时间（设备时钟不可信，仅供展示）',
    `received_at`    DATETIME     NOT NULL COMMENT '服务端接收时间（可信时间，自动归还按此计费）',
    `processed`      TINYINT      NOT NULL DEFAULT 0 COMMENT '业务处理结果：0待处理 1已处理 2处理失败',
    `process_result` VARCHAR(255)          DEFAULT NULL COMMENT '处理结果说明或失败原因',
    `rent_id`        BIGINT                DEFAULT NULL COMMENT '若触发自动归还，记录租借单ID',
    PRIMARY KEY (`id`),
    -- ★ 幂等锚点：三列组合唯一，即「同一设备、同一次开机、同一个序号」只允许一条。
    -- 这是整个防重复机制的落点，绝不能去掉或改成别的列组合。
    UNIQUE KEY `uk_event_dedup` (`device_id`, `boot_id`, `seq`),
    -- 排障时按时间倒序查看最近事件（索引名加 evt 前缀：MySQL 索引名库内必须唯一）
    KEY `idx_evt_received` (`received_at`),
    -- 查询「处理失败待排查」的事件
    KEY `idx_evt_processed` (`processed`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='设备事件（唯一键即幂等锚点）';


-- ============================================================================
-- 5. 给 bike 表补充 IoT 列（若用本脚本单独手工建表，需一并执行）
-- ----------------------------------------------------------------------------
-- 注意：正常由 Hibernate ddl-auto=update 自动加列。
-- 下列语句用于手工修复场景；重复执行会报「Duplicate column name」，
-- 可先查 SHOW COLUMNS FROM bike 确认是否已存在。
-- 全部可空，理由见文件头说明与 bike.sql。
-- ============================================================================
-- ALTER TABLE `bike`
--     ADD COLUMN `device_id`      BIGINT         DEFAULT NULL COMMENT '绑定的物联网设备ID（镜像列）' AFTER `remark`,
--     ADD COLUMN `iot_online`     TINYINT        DEFAULT NULL COMMENT '设备在线：0离线 1在线 NULL未装设备' AFTER `device_id`,
--     ADD COLUMN `battery`        TINYINT        DEFAULT NULL COMMENT '设备电量百分比' AFTER `iot_online`,
--     ADD COLUMN `lat`            DECIMAL(10, 7) DEFAULT NULL COMMENT '最近上报纬度' AFTER `battery`,
--     ADD COLUMN `lng`            DECIMAL(10, 7) DEFAULT NULL COMMENT '最近上报经度' AFTER `lat`,
--     ADD COLUMN `last_online_at` DATETIME       DEFAULT NULL COMMENT '最后收到上报的时间' AFTER `lng`,
--     ADD KEY `idx_device_id` (`device_id`);


-- ============================================================================
-- 常用查询参考
-- ============================================================================

-- 1. 设备台账总览（含绑定车辆编号）
-- SELECT d.id, d.device_no, d.online, d.last_online_at, d.last_seq, d.enabled,
--        b.bike_no, b.status AS bike_status, b.iot_online, b.battery
--   FROM device d LEFT JOIN bike b ON d.bike_id = b.id
--  ORDER BY d.id DESC;

-- 2. 当前离线设备（运维巡检）
-- SELECT device_no, last_online_at, TIMESTAMPDIFF(MINUTE, last_online_at, NOW()) AS minutes_ago
--   FROM device WHERE online = 0 ORDER BY last_online_at ASC;

-- 3. 某设备最近 20 条遥测（轨迹查看）
-- SELECT received_at, lock_state, battery, lat, lng, speed
--   FROM telemetry WHERE device_id = 1
--  ORDER BY received_at DESC LIMIT 20;

-- 4. 待排查的处理失败事件（自动归还未生效的主要原因在这里）
-- SELECT id, device_id, event_type, received_at, process_result
--   FROM iot_event WHERE processed = 2 ORDER BY received_at DESC;

-- 5. 检查幂等是否被绕过（同一 device+boot+seq 出现多行即为异常）
-- SELECT device_id, boot_id, seq, COUNT(*) AS cnt
--   FROM iot_event GROUP BY device_id, boot_id, seq HAVING cnt > 1;

-- 6. 各设备今日上报量（判断设备是否真的在按时上报）
-- SELECT d.device_no, COUNT(t.id) AS reports_today
--   FROM device d LEFT JOIN telemetry t
--     ON t.device_id = d.id AND t.received_at >= CURDATE()
--  GROUP BY d.id, d.device_no;

-- 7. 车队设备覆盖率（评估改造进度）
-- SELECT (SELECT COUNT(*) FROM bike WHERE device_id IS NOT NULL) AS equipped,
--        (SELECT COUNT(*) FROM bike) AS total_bikes;

-- 8. 数据量监控（遥测表增长情况，为保留期策略提供依据）
-- SELECT COUNT(*) AS tel_rows,
--        MIN(received_at) AS earliest, MAX(received_at) AS latest
--   FROM telemetry;
