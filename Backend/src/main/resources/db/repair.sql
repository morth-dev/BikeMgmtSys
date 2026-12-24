-- ============================================================
-- 电动自行车物联网监控系统 —— 维修保养建表脚本 (repair.sql)
-- ============================================================
-- 用途：创建维修保养记录表(repair_record)，对应前端
--       「车辆管理 → 维修保养(bike/repair)」页面。
--
-- 设计说明：
--   1. 与 bike 表的关系：repair_record.bike_id 外键关联 bike.id，
--      一辆车可以有多次维修历史（一对多）。
--   2. 与 bike.status 的联动（由后端 RepairService 保证）：
--        创建维修单   → 车辆状态置 2 维修中
--        维修完成     → 车辆状态回 0 空闲可租
--        判定报废     → 车辆状态置 3 已报废
--      联动统一走 BikeService.changeStatus（状态流转唯一入口），
--      本表不直接改 bike.status，避免绕过流转机校验。
--   3. 维修单状态 status 独立于车辆状态，含义如下：
--        0 = 维修中（进行中，可编辑/删除）
--        1 = 已完成（终态，费用与完成日期已定，仅留档）
--        2 = 判定报废（终态，车辆已转 3 已报废）
--   4. 费用 cost 用 DECIMAL(10,2) 而非浮点：金额计算不能有精度误差。
--
-- 执行方式（任选一种）：
--   ① MySQL 命令行：  mysql -uroot -proot < repair.sql
--   ② Navicat / DataGrip：直接打开本文件并运行
--   ③ 登录 MySQL 后执行 source 文件路径;
--   也可由 JPA(hibernate.ddl-auto: update) 自动建表，二者结果一致。
-- ============================================================

CREATE DATABASE IF NOT EXISTS bike_mgmt_sys
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE bike_mgmt_sys;

-- ============================================================
-- 维修保养记录表 repair_record
--   id          主键，自增
--   repair_no   维修单号（如 R20240925001），唯一，由后端按日期+序号生成
--   bike_id     送修车辆 → bike.id
--   fault_type  故障/维修类型（车胎故障、刹车故障、常规保养 等）
--   description 故障描述（用户/员工填写的问题现象）
--   report_date 送修日期
--   finish_date 完成日期（维修中时为空）
--   cost        维修费用（元，维修中时可为空，完成/报废时填写）
--   repairman   维修人
--   status      维修单状态：0维修中 1已完成 2判定报废
--   remark      备注
--   created_at  创建时间
--   updated_at  最后更新时间
--   version     乐观锁版本号（并发结单时防止已完成与判定报废互相覆盖）
-- ============================================================
CREATE TABLE IF NOT EXISTS `repair_record`
(
    `id`          BIGINT         NOT NULL AUTO_INCREMENT COMMENT '维修单ID，主键，自增',
    `repair_no`   VARCHAR(32)    NOT NULL                COMMENT '维修单号，唯一，如 R20240925001',
    `bike_id`     BIGINT         NOT NULL                COMMENT '送修车辆ID，关联bike.id',
    `fault_type`  VARCHAR(50)    NOT NULL                COMMENT '故障/维修类型，如 车胎故障/常规保养',
    `description` VARCHAR(500)            DEFAULT NULL    COMMENT '故障描述',
    `report_date` DATE           NOT NULL                COMMENT '送修日期',
    `finish_date` DATE                    DEFAULT NULL    COMMENT '完成日期，维修中时为空',
    `cost`        DECIMAL(10, 2)          DEFAULT NULL    COMMENT '维修费用（元）',
    `repairman`   VARCHAR(50)             DEFAULT NULL    COMMENT '维修人',
    `status`      TINYINT        NOT NULL DEFAULT 0      COMMENT '维修单状态：0维修中 1已完成 2判定报废',
    `remark`      VARCHAR(255)            DEFAULT NULL    COMMENT '备注',
    `created_at`  DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`  DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',

    -- 乐观锁版本号：避免同一张维修单被并发结单（同时「完成」与「报废」），
    -- 那会让车辆状态与维修结论互相矛盾。
    -- 必须带 DEFAULT 0：否则 STRICT_TRANS_TABLES 下会拒绝未指定本列的裸 INSERT。
    `version`     BIGINT         NOT NULL DEFAULT 0      COMMENT '乐观锁版本号',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_repair_no` (`repair_no`),
    KEY `idx_bike_id` (`bike_id`),
    KEY `idx_status` (`status`),
    KEY `idx_report_date` (`report_date`),
    CONSTRAINT `fk_repair_bike` FOREIGN KEY (`bike_id`) REFERENCES `bike` (`id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci COMMENT ='维修保养记录表';

-- ============================================================
-- 示例数据（可选，便于联调）
-- 注意：B20240004（id=4）在 bike.sql 中已是 status=2 维修中，
--       这里为它补一条进行中的维修单，使其与业务规则一致。
-- ============================================================
-- INSERT INTO `repair_record`
--     (`repair_no`, `bike_id`, `fault_type`, `description`, `report_date`, `repairman`, `status`, `remark`)
-- VALUES ('R20240901001', 4, '车胎故障', '后轮胎漏气，需更换内胎', '2024-09-01', '王师傅', 0, '待配件到货');

-- ============================================================
-- 常用查询参考
-- ============================================================
-- 维修单列表（连出车辆编号/品牌/类型）
-- SELECT r.id, r.repair_no, b.bike_no, t.name AS type_name, b.brand,
--        r.fault_type, r.report_date, r.finish_date, r.cost, r.repairman, r.status
--   FROM repair_record r
--   LEFT JOIN bike b      ON r.bike_id = b.id
--   LEFT JOIN bike_type t ON b.type_id = t.id
--  ORDER BY r.id DESC;
--
-- 某辆车的全部维修历史
-- SELECT * FROM repair_record WHERE bike_id = 4 ORDER BY id DESC;
--
-- 累计维修费用 / 维修单数量（统计报表用）
-- SELECT COUNT(*) AS total_count, IFNULL(SUM(cost), 0) AS total_cost
--   FROM repair_record WHERE status = 1;
