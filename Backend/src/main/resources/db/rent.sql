-- ============================================================================
-- 租借记录表 rent_record
-- 电动自行车物联网监控系统的租借/归还模块核心表
-- ============================================================================
-- 说明：
--   1) 本项目 spring.jpa.hibernate.ddl-auto=update，启动时会自动建表/加列，
--      本脚本为「参考脚本」，用于人工核对表结构与数据修复场景。
--   2) 金额一律 DECIMAL，不用 DOUBLE，避免出现 0.30000000000000004 类误差。
--   3) member_id / bike_id 只用普通索引 + 外键，不做 JPA 关联对象映射，
--      与项目既有风格（Bike.typeId、RepairRecord.bikeId）保持一致。
-- ============================================================================

CREATE TABLE IF NOT EXISTS rent_record (
    id                 BIGINT        NOT NULL AUTO_INCREMENT COMMENT '租借记录ID',

    -- 单号：J + 租借日期(yyyyMMdd) + 3位当日序号，如 J20240925001
    -- 前缀用 J（借）以区别于维修单的 R（Repair）
    rent_no            VARCHAR(32)   NOT NULL COMMENT '租借单号（J+日期+序号）',

    member_id          BIGINT        NOT NULL COMMENT '租借会员ID（关联 member.id）',
    bike_id            BIGINT        NOT NULL COMMENT '租借车辆ID（关联 bike.id）',

    -- 时间三要素：起租 / 应还 / 实还
    -- 用 DATETIME 而非 DATE：按小时计费，日期精度不够
    rent_time          DATETIME      NOT NULL COMMENT '起租时间',
    due_time           DATETIME      NOT NULL COMMENT '应归还时间（起租时间+租借时长）',
    return_time        DATETIME      NULL     COMMENT '实际归还时间（租借中为空）',

    -- 计费结果：归还时结算后写入
    rent_hours         INT           NULL     COMMENT '计费时长（小时，向上取整）',
    rent_fee           DECIMAL(10,2) NULL     COMMENT '租金（计费时长 × 单价）',

    deposit            DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT '本次收取的押金',

    -- 逾期费留痕：original 为系统按规则算出的值，overdue_fee 为实际收取值
    -- 两者不同即表示「人工减免」，waive_reason 记录原因，保证可审计
    original_overdue_fee DECIMAL(10,2) NULL   COMMENT '系统计算的逾期费（减免前，留痕用）',
    overdue_fee        DECIMAL(10,2) NULL     COMMENT '实际收取的逾期费（减免后）',
    waive_reason       VARCHAR(255)  NULL     COMMENT '逾期费减免原因（有减免时必填）',

    refund_deposit     DECIMAL(10,2) NULL     COMMENT '实退押金（押金 - 逾期费，不足则为 0）',

    extend_count       INT           NOT NULL DEFAULT 0 COMMENT '续租次数',

    -- 状态：0=租借中 1=已归还 2=已取消
    status             TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0租借中 1已归还 2已取消',

    remark             VARCHAR(255)  NULL     COMMENT '备注',

    created_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP
                                      ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',

    PRIMARY KEY (id),
    UNIQUE KEY uk_rent_no (rent_no),

    -- 外键：有租借记录的会员/车辆无法被删除，从而保护历史账目不被破坏
    KEY idx_rent_member (member_id),
    KEY idx_rent_bike (bike_id),
    KEY idx_rent_status (status),
    KEY idx_rent_time (rent_time),

    CONSTRAINT fk_rent_member FOREIGN KEY (member_id) REFERENCES member (id),
    CONSTRAINT fk_rent_bike   FOREIGN KEY (bike_id)   REFERENCES bike (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COMMENT = '租借记录表';


-- ============================================================================
-- 常用排查语句（人工使用，不参与自动执行）
-- ============================================================================
-- 1) 当前进行中的租借（归还管理页数据源）
--    SELECT r.rent_no, m.name AS 会员, b.bike_no AS 车辆, r.rent_time, r.due_time,
--           CASE WHEN NOW() > r.due_time THEN '已逾期' ELSE '正常' END AS 状态
--    FROM rent_record r
--    JOIN member m ON m.id = r.member_id
--    JOIN bike   b ON b.id = r.bike_id
--    WHERE r.status = 0 ORDER BY r.id DESC;
--
-- 2) 逾期未还清单（应当优先催还）
--    SELECT r.rent_no, m.name, m.phone, b.bike_no,
--           TIMESTAMPDIFF(HOUR, r.due_time, NOW()) AS 逾期小时
--    FROM rent_record r
--    JOIN member m ON m.id = r.member_id
--    JOIN bike   b ON b.id = r.bike_id
--    WHERE r.status = 0 AND NOW() > r.due_time ORDER BY r.due_time;
--
-- 3) 收入汇总（统计报表「收入与押金统计」口径）
--    SELECT SUM(rent_fee) AS 租金收入,
--           SUM(overdue_fee) AS 逾期费收入,
--           SUM(rent_fee) + COALESCE(SUM(overdue_fee), 0) AS 营业收入合计,
--           SUM(deposit) AS 累计收取押金
--    FROM rent_record WHERE status = 1;
--
-- 4) 人工减免记录（审计用）
--    SELECT rent_no, original_overdue_fee, overdue_fee, waive_reason
--    FROM rent_record
--    WHERE original_overdue_fee IS NOT NULL AND original_overdue_fee <> overdue_fee;
