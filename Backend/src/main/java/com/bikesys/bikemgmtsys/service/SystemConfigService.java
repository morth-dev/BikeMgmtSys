package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.SystemConfigDTO;
import com.bikesys.bikemgmtsys.entity.SystemConfig;
import com.bikesys.bikemgmtsys.exception.BizException;
import com.bikesys.bikemgmtsys.repository.SystemConfigRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 系统配置业务层
 * <p>
 * 本类有两个身份，都很重要：
 * <ol>
 *   <li><b>配置管理</b>（面向设置页）：分页、增改删、恢复默认、分组字典、类型校验。</li>
 *   <li><b>配置读取</b>（面向其它业务模块）：{@code getDecimal/getInt/getString} 等。
 *       租借、等级评定等模块**只应通过这里**读配置，不要自己解析字符串。</li>
 * </ol>
 * <p>
 * 关于「读不到配置时怎么办」的取舍：
 * 配置缺失时**返回默认值而不是抛异常**。因为缺一条「会员金卡门槛」不应该让
 * 整个会员列表打不开 —— 配置是运营参数，不是数据完整性约束。
 * 但类型非法（如费率被写成 "abc"）会在**写入时**就被拦住，
 * 所以读取路径上不会出现解析失败的情况。
 */
@Service
public class SystemConfigService {

    /** 分页参数上限：防止前端传入过大 size 拖垮数据库 */
    private static final int MAX_PAGE_SIZE = 100;

    /** 配置键长度上限，与 system_config 表 config_key VARCHAR(100) 保持一致 */
    private static final int MAX_KEY_LENGTH = 100;

    /** 配置名称长度上限 */
    private static final int MAX_NAME_LENGTH = 100;

    /** 配置分组长度上限 */
    private static final int MAX_GROUP_LENGTH = 50;

    /** 配置值长度上限 */
    private static final int MAX_VALUE_LENGTH = 500;

    /** 单位长度上限 */
    private static final int MAX_UNIT_LENGTH = 20;

    /** 备注长度上限 */
    private static final int MAX_REMARK_LENGTH = 255;

    /**
     * 配置键格式
     * <p>
     * 强制小写点分风格（如 rent.price.per.hour），目的是让键名看起来「像个常量」，
     * 顺带挡住中文键、空格键、大写键这类容易在代码中引发诡异问题的写法。
     * 校验针对**原始大小写**，不做静默转换（见 {@link #normalizeKey}）。
     */
    private static final Pattern KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9]*(\\.[a-z0-9]+)*$");

    /** 值类型白名单 */
    private static final List<String> VALUE_TYPES =
            List.of(SystemConfig.TYPE_STRING, SystemConfig.TYPE_INT,
                    SystemConfig.TYPE_DECIMAL, SystemConfig.TYPE_BOOLEAN);

    /** 值类型中文名（校验报错时用） */
    private static final Map<String, String> VALUE_TYPE_NAMES = Map.of(
            SystemConfig.TYPE_STRING, "文本",
            SystemConfig.TYPE_INT, "整数",
            SystemConfig.TYPE_DECIMAL, "小数",
            SystemConfig.TYPE_BOOLEAN, "布尔"
    );

    /**
     * 配置值缓存
     * <p>
     * 读配置发生在「每次租借计费」这类热路径上，而配置项总共十几条、
     * 几乎不变，因此全量缓存在内存里，读取退化为一次 Map 查找。
     * <p>
     * 一致性说明：写操作（增/改/删/恢复默认/初始化）后一律调用
     * {@link #evictCache()} 整体清空，因此同一 JVM 内不会读到旧值。
     * 若将来部署多实例，此缓存会短暂不一致 —— 届时改为定时刷新或引入
     * 外部配置中心，而不是在这里加复杂的分布式失效逻辑。
     */
    private final Map<String, SystemConfig> cache = new ConcurrentHashMap<>();

    /** 缓存是否已加载（区分「缓存为空」与「从未加载」） */
    private volatile boolean cacheLoaded = false;

    private final SystemConfigRepository configRepository;

    public SystemConfigService(SystemConfigRepository configRepository) {
        this.configRepository = configRepository;
    }

    // ==================================================================
    // 一、配置读取（供其它业务模块调用）
    // ==================================================================

    /**
     * 读取配置项（不存在则返回 null）
     *
     * @param key 配置键
     * @return 配置实体，或 null
     */
    public SystemConfig getConfig(String key) {
        ensureCache();
        return cache.get(key);
    }

    /**
     * 读取字符串配置
     * <p>
     * 未配置时返回 defaultValue，而不是抛异常 —— 配置缺失不该让业务页面打不开。
     *
     * @param key          配置键
     * @param defaultValue 缺失时的兜底值
     * @return 配置值
     */
    public String getString(String key, String defaultValue) {
        SystemConfig config = getConfig(key);
        if (config == null || !StringUtils.hasText(config.getConfigValue())) {
            return defaultValue;
        }
        return config.getConfigValue().trim();
    }

    /**
     * 读取整数配置
     *
     * @param key          配置键
     * @param defaultValue 缺失或非法时的兜底值
     * @return 整数值
     */
    public int getInt(String key, int defaultValue) {
        String raw = getString(key, null);
        if (raw == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            // 写入时已强校验类型，此处属数据被外部直接改库的兜底
            return defaultValue;
        }
    }

    /**
     * 读取小数配置（金额、费率一律用它）
     *
     * @param key          配置键
     * @param defaultValue 缺失或非法时的兜底值
     * @return 小数值
     */
    public BigDecimal getDecimal(String key, BigDecimal defaultValue) {
        String raw = getString(key, null);
        if (raw == null) {
            return defaultValue;
        }
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 读取布尔配置
     *
     * @param key          配置键
     * @param defaultValue 缺失时的兜底值
     * @return 布尔值
     */
    public boolean getBoolean(String key, boolean defaultValue) {
        String raw = getString(key, null);
        if (raw == null) {
            return defaultValue;
        }
        return Boolean.parseBoolean(raw);
    }

    /**
     * 清空缓存
     * <p>
     * **所有写操作之后必须调用**，否则同进程内会持续读到旧配置。
     */
    private void evictCache() {
        cache.clear();
        cacheLoaded = false;
    }

    /**
     * 惰性加载全量配置到缓存
     */
    private void ensureCache() {
        if (cacheLoaded) {
            return;
        }
        synchronized (this) {
            if (cacheLoaded) {
                return;
            }
            Map<String, SystemConfig> loaded = new ConcurrentHashMap<>();
            configRepository.findAll().forEach(item -> loaded.put(item.getConfigKey(), item));
            cache.clear();
            cache.putAll(loaded);
            cacheLoaded = true;
        }
    }

    // ==================================================================
    // 二、配置管理（供设置页调用）
    // ==================================================================

    /**
     * 配置分页查询
     *
     * @param page    页码（从 1 开始）
     * @param size    每页条数
     * @param keyword 关键字（配置键 / 配置名称 模糊，可空）
     * @param group   分组（精确，可空）
     * @return 分页结果
     */
    public PageResult<SystemConfigDTO> pageConfigs(int page, int size, String keyword, String group) {
        Pageable pageable = PageRequest.of(
                normalizePage(page) - 1,
                normalizeSize(size),
                Sort.by(Sort.Direction.ASC, "sortOrder").and(Sort.by(Sort.Direction.ASC, "id")));

        Page<SystemConfig> result = configRepository.findAll((root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (StringUtils.hasText(keyword)) {
                String like = "%" + keyword.trim() + "%";
                predicates.add(cb.or(
                        cb.like(root.get("configKey"), like),
                        cb.like(root.get("configName"), like)
                ));
            }
            if (StringUtils.hasText(group)) {
                predicates.add(cb.equal(root.get("configGroup"), group.trim()));
            }
            return predicates.isEmpty() ? cb.conjunction() : cb.and(predicates.toArray(new Predicate[0]));
        }, pageable);

        return PageResult.of(result, SystemConfigDTO::of);
    }

    /**
     * 全部配置（按分组 + 排序号），设置页按分组渲染用
     *
     * @return 配置列表
     */
    public List<SystemConfigDTO> listAll() {
        return configRepository.findAllByOrderBySortOrderAscIdAsc()
                .stream().map(SystemConfigDTO::of).toList();
    }

    /**
     * 配置详情
     *
     * @param id 配置 ID
     * @return 展示对象
     */
    public SystemConfigDTO getConfigById(Long id) {
        return SystemConfigDTO.of(requireConfig(id));
    }

    /**
     * 新增配置
     *
     * @param config 配置信息
     * @return 新建后的展示对象
     */
    @Transactional
    public SystemConfigDTO addConfig(SystemConfig config) {
        String key = normalizeKey(config.getConfigKey());
        validateKeyFormat(key);
        if (configRepository.existsByConfigKey(key)) {
            throw new BizException("配置键已存在：" + key);
        }

        config.setId(null);
        config.setConfigKey(key);
        config.setConfigName(requireName(config.getConfigName()));
        config.setConfigGroup(requireGroup(config.getConfigGroup()));
        config.setValueType(validateValueType(config.getValueType()));
        config.setUnit(checkLength(config.getUnit(), MAX_UNIT_LENGTH, "单位"));
        config.setRemark(checkLength(config.getRemark(), MAX_REMARK_LENGTH, "备注"));

        // 新增的配置一律视为自定义项：不让接口把 built_in 设成 true，
        // 否则前端可以伪造出一个「不可删除」的配置把用户自己坑住
        config.setBuiltIn(false);
        config.setSortOrder(config.getSortOrder() == null ? 0 : config.getSortOrder());

        // 值按声明类型强校验：这一关是整张表可信度的来源
        String value = validateValue(config.getConfigValue(), config.getValueType(), key);
        config.setConfigValue(value);

        // 未提供出厂默认值时，用当前值兜底，保证「恢复默认」始终有值可用
        if (!StringUtils.hasText(config.getDefaultValue())) {
            config.setDefaultValue(value);
        } else {
            config.setDefaultValue(validateValue(config.getDefaultValue(), config.getValueType(), key));
        }

        SystemConfigDTO dto = SystemConfigDTO.of(configRepository.save(config));
        evictCache();
        ensureThresholdOrder();
        return dto;
    }

    /**
     * 编辑配置
     * <p>
     * 可改：名称、分组、值类型、单位、备注、排序、默认值、配置值。
     * 不可改：配置键（业务代码按它取值，改名等于把引用它的功能全部改坏）。
     *
     * @param id     配置 ID
     * @param config 待更新字段
     * @return 更新后的展示对象
     */
    @Transactional
    public SystemConfigDTO updateConfig(Long id, SystemConfig config) {
        SystemConfig existing = requireConfig(id);

        // 配置键不可编辑：租借等模块按字面量引用它，改名会让引用静默失效
        if (StringUtils.hasText(config.getConfigKey())
                && !existing.getConfigKey().equals(config.getConfigKey().trim())) {
            throw new BizException("配置键不允许修改（业务代码按配置键读取该值）");
        }

        if (StringUtils.hasText(config.getConfigName())) {
            existing.setConfigName(requireName(config.getConfigName()));
        }
        if (StringUtils.hasText(config.getConfigGroup())) {
            existing.setConfigGroup(requireGroup(config.getConfigGroup()));
        }
        if (config.getSortOrder() != null) {
            existing.setSortOrder(config.getSortOrder());
        }
        if (config.getUnit() != null) {
            existing.setUnit(checkLength(config.getUnit(), MAX_UNIT_LENGTH, "单位"));
        }
        if (config.getRemark() != null) {
            existing.setRemark(checkLength(config.getRemark(), MAX_REMARK_LENGTH, "备注"));
        }

        // 值类型可以改，但改完后必须重新校验配置值 ——
        // 否则会出现「类型是 INT、值是 abc」的组合，读取时就只能靠兜底值掩盖
        String valueType = existing.getValueType();
        if (StringUtils.hasText(config.getValueType())) {
            valueType = validateValueType(config.getValueType());
            existing.setValueType(valueType);
        }

        if (config.getConfigValue() != null) {
            existing.setConfigValue(
                    validateValue(config.getConfigValue(), valueType, existing.getConfigKey()));
        }
        if (config.getDefaultValue() != null) {
            existing.setDefaultValue(
                    validateValue(config.getDefaultValue(), valueType, existing.getConfigKey()));
        }

        // builtIn 不允许通过接口修改：它是「是否被代码依赖」的事实，
        // 不是一项可以随手切换的偏好
        SystemConfig saved = configRepository.save(existing);
        evictCache();
        ensureThresholdOrder();
        return SystemConfigDTO.of(saved);
    }

    /**
     * 删除配置
     * <p>
     * 内置配置（built_in = true）不允许删除：业务代码依赖它们，
     * 删掉会让租借、等级评定等功能取不到值。可以改值，但别删。
     *
     * @param id 配置 ID
     */
    @Transactional
    public void deleteConfig(Long id) {
        SystemConfig existing = requireConfig(id);
        if (Boolean.TRUE.equals(existing.getBuiltIn())) {
            throw new BizException("「" + existing.getConfigName() + "」是系统内置配置，不允许删除（可修改其值）");
        }
        configRepository.delete(existing);
        evictCache();
    }

    /**
     * 恢复为出厂默认值
     *
     * @param id 配置 ID
     * @return 恢复后的展示对象
     */
    @Transactional
    public SystemConfigDTO restoreDefault(Long id) {
        SystemConfig existing = requireConfig(id);
        if (!StringUtils.hasText(existing.getDefaultValue())) {
            throw new BizException("该配置没有记录出厂默认值，无法恢复");
        }
        existing.setConfigValue(existing.getDefaultValue());
        SystemConfig saved = configRepository.save(existing);
        evictCache();
        ensureThresholdOrder();
        return SystemConfigDTO.of(saved);
    }

    /**
     * 批量更新配置值（设置页「保存全部」）
     * <p>
     * 加 {@code @Transactional}：要么全部生效，要么全部不生效。
     * 否则一次保存中若第 3 条校验失败，前 2 条已落库，用户会看到
     * 「提示失败但部分值变了」的诡异状态。
     *
     * @param items [{configKey, configValue}]
     * @return 成功更新的条数
     */
    @Transactional
    public int batchUpdateValues(List<Map<String, String>> items) {
        if (items == null || items.isEmpty()) {
            throw new BizException("没有需要保存的配置项");
        }
        int updated = 0;
        for (Map<String, String> item : items) {
            String key = normalizeKey(item.get("configKey"));
            // 也做格式校验：否则「输入 Test.Upper」只会报「配置不存在」，
            // 而真正原因是大小写不合规，提示词会把人带偏
            validateKeyFormat(key);
            SystemConfig existing = configRepository.findByConfigKey(key)
                    .orElseThrow(() -> BizException.notFound("配置不存在：" + key));
            existing.setConfigValue(
                    validateValue(item.get("configValue"), existing.getValueType(), key));
            configRepository.save(existing);
            updated++;
        }
        evictCache();
        ensureThresholdOrder();
        return updated;
    }

    /**
     * 校验「门槛」类配置之间的大小关系
     * <p>
     * 单条配置的类型校验管不了跨配置的语义约束。以会员等级为例：
     * 若银卡门槛被改成 2000、金卡仍是 1000，则累计消费 1500 元的会员
     * 会被评为银卡 —— 数据本身合法，等级却违背常识，且极难被发现。
     * <p>
     * 因此在校验时抛出异常。由于所有写操作都在 {@code @Transactional} 内，
     * 此处抛异常会让整个事务回滚，**非法值不会落库**，
     * 而不只是「报个错但值已经改了」。
     */
    private void ensureThresholdOrder() {
        BigDecimal silver = getDecimal(SystemConfig.KEY_MEMBER_SILVER_THRESHOLD, null);
        BigDecimal gold = getDecimal(SystemConfig.KEY_MEMBER_GOLD_THRESHOLD, null);
        // 两者都存在时才比较：只填了一个说明是自定义/残缺环境，不做假设
        if (silver == null || gold == null) {
            return;
        }
        if (silver.compareTo(gold) >= 0) {
            throw new BizException(String.format(
                    "银卡会员门槛（%s）必须低于金卡会员门槛（%s）",
                    silver.stripTrailingZeros().toPlainString(),
                    gold.stripTrailingZeros().toPlainString()));
        }
    }

    /**
     * 分组字典（设置页左侧分区导航）
     *
     * @return 分组名列表（按配置的排序号顺序去重）
     */
    public List<String> listGroups() {
        Map<String, String> groups = new LinkedHashMap<>();
        configRepository.findAllByOrderBySortOrderAscIdAsc()
                .forEach(item -> groups.putIfAbsent(item.getConfigGroup(), item.getConfigGroup()));
        return new ArrayList<>(groups.keySet());
    }

    /**
     * 值类型字典
     *
     * @return [{valueType, valueTypeName}]
     */
    public List<Map<String, String>> listValueTypes() {
        return VALUE_TYPES.stream()
                .map(type -> Map.of("valueType", type, "valueTypeName", VALUE_TYPE_NAMES.get(type)))
                .toList();
    }

    // ==================================================================
    // 三、校验辅助
    // ==================================================================

    /**
     * 按声明类型校验并归一化配置值
     * <p>
     * 这是整张配置表可信度的来源：类型校验只做在这一个入口，
     * 读取侧就不必再做防御，也不必担心业务代码算出 NaN。
     *
     * @param raw       原始值
     * @param valueType 声明类型
     * @param key       配置键（报错信息用）
     * @return 归一化后的值
     */
    private String validateValue(String raw, String valueType, String key) {
        if (raw == null) {
            throw new BizException("配置值不能为空：" + key);
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            throw new BizException("配置值不能为空：" + key);
        }
        if (value.length() > MAX_VALUE_LENGTH) {
            throw new BizException("配置值长度不能超过 " + MAX_VALUE_LENGTH + " 个字符");
        }

        switch (valueType) {
            case SystemConfig.TYPE_INT -> {
                try {
                    Integer.parseInt(value);
                } catch (NumberFormatException e) {
                    throw new BizException("「" + key + "」的值必须是整数，当前为：" + value);
                }
            }
            case SystemConfig.TYPE_DECIMAL -> {
                BigDecimal decimal;
                try {
                    decimal = new BigDecimal(value);
                } catch (NumberFormatException e) {
                    throw new BizException("「" + key + "」的值必须是数字，当前为：" + value);
                }
                // 费率与金额不允许为负：负数会让「租车倒找钱」这类逻辑错误
                // 以看似正常的数据形式潜伏下来，必须在入口拦掉
                if (decimal.compareTo(BigDecimal.ZERO) < 0) {
                    throw new BizException("「" + key + "」的值不能为负数");
                }
            }
            case SystemConfig.TYPE_BOOLEAN -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                    throw new BizException("「" + key + "」的值必须是 true 或 false，当前为：" + value);
                }
                value = value.toLowerCase();
            }
            default -> {
                // STRING：无额外约束
            }
        }
        return value;
    }

    /**
     * 校验值类型合法性
     *
     * @param valueType 值类型
     * @return 归一化后的值类型
     */
    private String validateValueType(String valueType) {
        if (!StringUtils.hasText(valueType)) {
            throw new BizException("请选择值类型");
        }
        String type = valueType.trim().toUpperCase();
        if (!VALUE_TYPES.contains(type)) {
            throw new BizException("值类型只能是 " + String.join(" / ", VALUE_TYPES));
        }
        return type;
    }

    /**
     * 校验配置键格式
     *
     * @param key 配置键
     */
    private void validateKeyFormat(String key) {
        if (!StringUtils.hasText(key)) {
            throw new BizException("配置键不能为空");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new BizException("配置键长度不能超过 " + MAX_KEY_LENGTH + " 个字符");
        }
        if (!KEY_PATTERN.matcher(key).matches()) {
            throw new BizException("配置键只能由小写字母、数字和点组成，且以字母开头（如 rent.price.per.hour）");
        }
    }

    /**
     * 归一化配置键
     * <p>
     * **只去空格，不转小写**。曾试过在这里 toLowerCase()，但那会让
     * 「输入 Test.Upper → 存成 test.upper」静默通过，与
     * {@link #KEY_PATTERN} 声明的小写规则自相矛盾：
     * 用户在界面上创建了 Test.Upper，却在代码里必须写 test.upper 才取得到值。
     * 这类「你写的和它存的不一样」是最难排查的错误，故改为显式拒绝。
     *
     * @param key 原始键
     * @return 去除首尾空格的键
     */
    private String normalizeKey(String key) {
        return key == null ? null : key.trim();
    }

    /**
     * 校验并返回配置名称
     *
     * @param name 名称
     * @return 名称
     */
    private String requireName(String name) {
        if (!StringUtils.hasText(name)) {
            throw new BizException("请输入配置名称");
        }
        return checkLength(name.trim(), MAX_NAME_LENGTH, "配置名称");
    }

    /**
     * 校验并返回配置分组
     *
     * @param group 分组
     * @return 分组
     */
    private String requireGroup(String group) {
        if (!StringUtils.hasText(group)) {
            throw new BizException("请输入配置分组");
        }
        return checkLength(group.trim(), MAX_GROUP_LENGTH, "配置分组");
    }

    /**
     * 长度校验（不截断，直接拒绝 —— 静默截断会让用户以为存进去了）
     *
     * @param value     原值
     * @param maxLength 上限
     * @param label     字段名
     * @return 处理后的值
     */
    private String checkLength(String value, int maxLength, String label) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLength) {
            throw new BizException(label + "长度不能超过 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    /**
     * 取配置实体，不存在则抛 404
     *
     * @param id 配置 ID
     * @return 配置实体
     */
    private SystemConfig requireConfig(Long id) {
        return configRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("配置不存在或已被删除"));
    }

    /**
     * 归一化页码（最小为 1）
     */
    private int normalizePage(int page) {
        return Math.max(page, 1);
    }

    /**
     * 归一化每页条数（1 ~ MAX_PAGE_SIZE）
     */
    private int normalizeSize(int size) {
        if (size < 1) {
            return 10;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }
}
