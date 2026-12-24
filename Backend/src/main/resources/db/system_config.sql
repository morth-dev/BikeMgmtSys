-- ============================================================================
-- 系统设置模块 —— 系统配置表
-- ============================================================================
-- 说明：本项目 application.yaml 配置了 spring.jpa.hibernate.ddl-auto=update，
--       应用启动时 Hibernate 会自动建表/加列，本脚本**仅作参考与手工排查用**。
--
--       内置配置项的填充**不靠本脚本**，而是由
--       com.bikesys.bikemgmtsys.config.SystemConfigInitializer 在启动时完成
--       （只补缺、不覆盖），避免出现「建表」与「填数据」两件事分批发生。
-- ============================================================================

CREATE TABLE IF NOT EXISTS system_config
(
    id            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '配置ID',
    config_key    VARCHAR(100) NOT NULL COMMENT '配置键（业务代码按此读取，唯一）',
    config_value  VARCHAR(500) NOT NULL COMMENT '配置值（统一字符串存储，按 value_type 解释）',
    config_name   VARCHAR(100) NOT NULL COMMENT '配置名称（中文，界面展示）',
    config_group  VARCHAR(50)  NOT NULL COMMENT '配置分组（界面分区依据；group 是保留字故用 config_group）',
    value_type    VARCHAR(20)  NOT NULL COMMENT '值类型：STRING / INT / DECIMAL / BOOLEAN',
    unit          VARCHAR(20)           DEFAULT NULL COMMENT '单位（元/小时、元、分钟等，纯展示）',
    default_value VARCHAR(500)          DEFAULT NULL COMMENT '出厂默认值（恢复默认按钮读取）',
    built_in      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否内置：1=业务代码依赖（可改值不可删） 0=自定义',
    sort_order    INT          NOT NULL DEFAULT 0 COMMENT '排序序号（设置页升序展示）',
    remark        VARCHAR(255)          DEFAULT NULL COMMENT '备注说明',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最后更新时间',
    PRIMARY KEY (id),
    -- 配置键唯一：同一个键存在两条记录会让「读到哪个值」取决于数据库返回顺序
    UNIQUE KEY uk_config_key (config_key),
    KEY idx_config_group (config_group)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='系统配置表';


-- ============================================================================
-- 内置配置项参考数据
-- ----------------------------------------------------------------------------
-- 正常情况下由 SystemConfigInitializer 自动插入。
-- 下面语句用于「手工修复」场景（如误删后不想重启应用）。
-- 使用 INSERT IGNORE：已存在的配置键不会被覆盖，保护用户改过的值。
-- ============================================================================

INSERT IGNORE INTO system_config
(config_key, config_value, config_name, config_group, value_type, unit, default_value, built_in, sort_order, remark)
VALUES
-- ---------------- 计费规则（租借模块读取） ----------------
('rent.price.per.hour', '3.00', '租金单价', '计费规则', 'DECIMAL', '元/小时', '3.00', 1, 10,
 '按小时计费的基准单价，租借结算时用于计算租金'),

('rent.deposit.standard', '100.00', '押金标准', '计费规则', 'DECIMAL', '元', '100.00', 1, 20,
 '租车时收取的押金金额，归还确认无损后退还'),

('rent.overdue.rate', '5.00', '逾期费率', '计费规则', 'DECIMAL', '元/小时', '5.00', 1, 30,
 '超过应还时间后，每小时的额外费用'),

('rent.overdue.grace.minutes', '10', '逾期宽限', '计费规则', 'INT', '分钟', '10', 1, 40,
 '超过应还时间多少分钟内不计逾期费，避免几分钟的迟到就罚款'),

-- ---------------- 业务限制 ----------------
('rent.max.duration.hours', '72', '单次最长租借时长', '业务限制', 'INT', '小时', '72', 1, 50,
 '单笔租借允许的最长时长，超过则需先归还再重新租借'),

-- ---------------- 会员等级（用户管理模块读取） ----------------
('member.level.silver.threshold', '500.00', '银卡会员门槛', '会员等级', 'DECIMAL', '元', '500.00', 1, 60,
 '累计消费达到该金额后自动升级为银卡会员'),

('member.level.gold.threshold', '1000.00', '金卡会员门槛', '会员等级', 'DECIMAL', '元', '1000.00', 1, 70,
 '累计消费达到该金额后自动升级为金卡会员'),

-- ---------------- 物联网（IoT 接入） ----------------
-- 默认值一律为「关闭 / 保守」，保证不接设备时系统行为与升级前完全一致。
-- 注意：MQTT 连接参数（broker 地址/用户名/密码/CA 证书）**不存在本表**，
--       它们放在 application-local.yaml（已 gitignore）。原因：
--         ① 建立连接发生在应用启动阶段，早于 SystemConfigService 可用；
--         ② MQTT 密码是设备凭证，不应明文存进业务数据库。
('iot.enabled', 'false', '物联网总开关', '物联网', 'BOOLEAN', '', 'false', 1, 80,
 '关闭后完全忽略设备上报，系统退回纯人工模式；设备数据仍会保留'),

('iot.offline.threshold.seconds', '300', '设备离线阈值', '物联网', 'INT', '秒', '300', 1, 90,
 '超过该时长未收到上报即判定设备离线；过大则离线发现不及时，过小则易误判'),

('iot.telemetry.interval.seconds', '30', '期望上报间隔', '物联网', 'INT', '秒', '30', 1, 100,
 '仅用于界面文案与流量核算，不参与报文校验；低于 8 秒可能超出免费流量额度'),

('iot.auto.return.enabled', 'false', '关锁自动归还', '物联网', 'BOOLEAN', '', 'false', 1, 110,
 '打开后设备关锁即自动结算并退还押金（会动钱），建议先用模拟器验证上报可靠后再开启'),

('iot.offline.block.rent', 'false', '离线禁止租借', '物联网', 'BOOLEAN', '', 'false', 1, 120,
 '打开后设备离线（或未装设备）的车辆不允许租出，可防止「骑走却断网的车被重复租出」');


-- ============================================================================
-- 常用查询参考
-- ============================================================================

-- 1. 查看全部配置（按分组 + 排序）
-- SELECT config_key, config_value, config_name, config_group, value_type, unit, built_in
-- FROM system_config
-- ORDER BY sort_order, id;

-- 2. 只看业务代码依赖的内置配置
-- SELECT config_key, config_value, config_name
-- FROM system_config
-- WHERE built_in = 1
-- ORDER BY sort_order;

-- 3. 读取某项配置的当前值（业务代码实际读到的就是它）
-- SELECT config_value FROM system_config WHERE config_key = 'rent.price.per.hour';

-- 4. 按分组统计配置数量
-- SELECT config_group, COUNT(*) AS cnt FROM system_config GROUP BY config_group;

-- 5. 修改费率（等价于设置页上的操作；业务代码读取时有缓存，
--    通过界面改会自动失效缓存，直接改库需重启应用才生效）
-- UPDATE system_config SET config_value = '5.00' WHERE config_key = 'rent.price.per.hour';

-- 6. 恢复出厂默认值
-- UPDATE system_config
-- SET config_value = default_value
-- WHERE config_key = 'rent.price.per.hour';
