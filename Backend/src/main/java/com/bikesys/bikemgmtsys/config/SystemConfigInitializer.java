package com.bikesys.bikemgmtsys.config;

import com.bikesys.bikemgmtsys.entity.SystemConfig;
import com.bikesys.bikemgmtsys.repository.SystemConfigRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 系统配置初始化器
 * <p>
 * 应用启动时确保**内置配置项**存在。设计要点：
 * <ol>
 *   <li><b>只补缺、不覆盖</b>：已存在的配置键一律跳过。
 *       否则用户把租金调成 3 元/小时、重启一次就被打回默认值 ——
 *       这种「重启丢配置」的 bug 极难被用户联想到根因。</li>
 *   <li><b>自愈</b>：手工删库或换新环境时，重启即恢复出厂配置，
 *       不需要人工执行 SQL。</li>
 *   <li><b>不依赖 db/*.sql 脚本</b>：项目用 Hibernate ddl-auto=update，
 *       db 下的脚本仅作参考。把种子数据放在代码里，
 *       才能保证「建表」与「填数据」这两件事必然一起发生。</li>
 * </ol>
 * <p>
 * 选择 {@link ApplicationRunner} 而非 {@code @PostConstruct}：
 * 前者在容器完全就绪、Hibernate 建表语句执行完毕之后运行，
 * 不会出现「表还没建就插入」的时序问题。
 */
@Component
public class SystemConfigInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SystemConfigInitializer.class);

    /** 配置分组：计费规则（租借模块读取） */
    public static final String GROUP_RENT = "计费规则";

    /** 配置分组：会员等级（用户管理模块读取） */
    public static final String GROUP_MEMBER = "会员等级";

    /** 配置分组：业务限制 */
    public static final String GROUP_LIMIT = "业务限制";

    /** 配置分组：物联网 */
    public static final String GROUP_IOT = "物联网";

    private final SystemConfigRepository configRepository;

    public SystemConfigInitializer(SystemConfigRepository configRepository) {
        this.configRepository = configRepository;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<SystemConfig> defaults = builtInDefaults();

        int inserted = 0;
        for (SystemConfig item : defaults) {
            if (configRepository.existsByConfigKey(item.getConfigKey())) {
                // 已存在则完全不动：尊重用户在设置页改过的值
                continue;
            }
            configRepository.save(item);
            inserted++;
        }

        if (inserted > 0) {
            log.info("系统配置初始化完成：新增 {} 项内置配置（共 {} 项）", inserted, defaults.size());
        } else {
            log.debug("系统配置已就绪：{} 项内置配置均存在", defaults.size());
        }
    }

    /**
     * 内置配置清单
     * <p>
     * 这些键被业务代码按字面量引用，因此都标记 builtIn=true：
     * 值可以改，但不允许删除（删了会让对应功能取不到配置）。
     *
     * @return 内置配置列表
     */
    private List<SystemConfig> builtInDefaults() {
        return List.of(
                // ---------------- 计费规则（租借模块读取） ----------------
                build(SystemConfig.KEY_RENT_PRICE_PER_HOUR, "3.00", "租金单价",
                        GROUP_RENT, SystemConfig.TYPE_DECIMAL, "元/小时", 10,
                        "按小时计费的基准单价，租借结算时用于计算租金"),

                build(SystemConfig.KEY_RENT_DEPOSIT, "100.00", "押金标准",
                        GROUP_RENT, SystemConfig.TYPE_DECIMAL, "元", 20,
                        "租车时收取的押金金额，归还确认无损后退还"),

                build(SystemConfig.KEY_RENT_OVERDUE_RATE, "5.00", "逾期费率",
                        GROUP_RENT, SystemConfig.TYPE_DECIMAL, "元/小时", 30,
                        "超过应还时间后，每小时的额外费用"),

                build(SystemConfig.KEY_RENT_OVERDUE_GRACE, "10", "逾期宽限",
                        GROUP_RENT, SystemConfig.TYPE_INT, "分钟", 40,
                        "超过应还时间多少分钟内不计逾期费，避免几分钟的迟到就罚款"),

                // ---------------- 业务限制 ----------------
                build(SystemConfig.KEY_RENT_MAX_HOURS, "72", "单次最长租借时长",
                        GROUP_LIMIT, SystemConfig.TYPE_INT, "小时", 50,
                        "单笔租借允许的最长时长，超过则需先归还再重新租借"),

                // ---------------- 会员等级（用户管理模块读取） ----------------
                build(SystemConfig.KEY_MEMBER_SILVER_THRESHOLD, "500.00", "银卡会员门槛",
                        GROUP_MEMBER, SystemConfig.TYPE_DECIMAL, "元", 60,
                        "累计消费达到该金额后自动升级为银卡会员"),

                build(SystemConfig.KEY_MEMBER_GOLD_THRESHOLD, "1000.00", "金卡会员门槛",
                        GROUP_MEMBER, SystemConfig.TYPE_DECIMAL, "元", 70,
                        "累计消费达到该金额后自动升级为金卡会员"),

                // ---------------- 物联网（IoT 接入） ----------------
                // 默认值一律为「关闭 / 保守」，保证不接设备时系统行为与升级前完全一致。
                build(SystemConfig.KEY_IOT_ENABLED, "false", "物联网总开关",
                        GROUP_IOT, SystemConfig.TYPE_BOOLEAN, "", 80,
                        "关闭后完全忽略设备上报，系统退回纯人工模式；设备数据仍会保留"),

                build(SystemConfig.KEY_IOT_OFFLINE_THRESHOLD,
                        String.valueOf(SystemConfig.DEFAULT_IOT_OFFLINE_THRESHOLD),
                        "设备离线阈值",
                        GROUP_IOT, SystemConfig.TYPE_INT, "秒", 90,
                        "超过该时长未收到上报即判定设备离线；过大则离线发现不及时，过小则易误判"),

                build(SystemConfig.KEY_IOT_TELEMETRY_INTERVAL,
                        String.valueOf(SystemConfig.DEFAULT_IOT_TELEMETRY_INTERVAL),
                        "期望上报间隔",
                        GROUP_IOT, SystemConfig.TYPE_INT, "秒", 100,
                        "仅用于界面文案与物联网流量核算，不参与报文校验；低于 8 秒可能超出免费流量额度"),

                build(SystemConfig.KEY_IOT_AUTO_RETURN_ENABLED, "false", "关锁自动归还",
                        GROUP_IOT, SystemConfig.TYPE_BOOLEAN, "", 110,
                        "打开后设备关锁即自动结算并退还押金（会动钱），建议先用模拟器验证上报可靠后再开启"),

                build(SystemConfig.KEY_IOT_OFFLINE_BLOCK_RENT, "false", "离线禁止租借",
                        GROUP_IOT, SystemConfig.TYPE_BOOLEAN, "", 120,
                        "打开后设备离线（或未装设备）的车辆不允许租出，可防止「骑走却断网的车被重复租出」")
        );
    }

    /**
     * 构造内置配置项
     *
     * @param key          配置键
     * @param value        出厂值与默认值（两者一致）
     * @param name         中文名称
     * @param group        分组
     * @param valueType    值类型
     * @param unit         单位
     * @param sortOrder    排序序号
     * @param remark       备注说明
     * @return 配置实体
     */
    private SystemConfig build(String key, String value, String name, String group,
                               String valueType, String unit, int sortOrder, String remark) {
        SystemConfig config = new SystemConfig();
        config.setConfigKey(key);
        config.setConfigValue(value);
        config.setConfigName(name);
        config.setConfigGroup(group);
        config.setValueType(valueType);
        config.setUnit(unit);
        // 出厂默认值 = 初始值：「恢复默认」按钮靠它
        config.setDefaultValue(value);
        config.setBuiltIn(true);
        config.setSortOrder(sortOrder);
        config.setRemark(remark);
        return config;
    }
}
