package com.bikesys.bikemgmtsys.dto;

import com.bikesys.bikemgmtsys.entity.SystemConfig;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 系统配置展示对象
 * <p>
 * 与实体的差别很小，保留 DTO 这层的价值在于：
 * 界面需要的「展示用派生信息」（如类型中文名）在这里算好，
 * 前端不必再维护一份 valueType → 中文 的映射表。
 */
@Data
public class SystemConfigDTO {

    /** 配置ID */
    private Long id;

    /** 配置键 */
    private String configKey;

    /** 配置值（字符串形式，界面按 valueType 决定用什么控件编辑） */
    private String configValue;

    /** 配置名称（中文） */
    private String configName;

    /** 配置分组（界面分区依据） */
    private String configGroup;

    /** 值类型：STRING / INT / DECIMAL / BOOLEAN */
    private String valueType;

    /** 值类型中文名 */
    private String valueTypeName;

    /** 单位 */
    private String unit;

    /** 出厂默认值（「恢复默认」按钮用） */
    private String defaultValue;

    /** 是否内置配置（内置项可改值、不可删除） */
    private Boolean builtIn;

    /** 排序序号 */
    private Integer sortOrder;

    /** 备注 */
    private String remark;

    /** 最后更新时间 */
    private LocalDateTime updatedAt;

    /**
     * 实体 → 展示对象
     *
     * @param entity 配置实体
     * @return 展示对象
     */
    public static SystemConfigDTO of(SystemConfig entity) {
        SystemConfigDTO dto = new SystemConfigDTO();
        dto.setId(entity.getId());
        dto.setConfigKey(entity.getConfigKey());
        dto.setConfigValue(entity.getConfigValue());
        dto.setConfigName(entity.getConfigName());
        dto.setConfigGroup(entity.getConfigGroup());
        dto.setValueType(entity.getValueType());
        dto.setValueTypeName(valueTypeName(entity.getValueType()));
        dto.setUnit(entity.getUnit());
        dto.setDefaultValue(entity.getDefaultValue());
        dto.setBuiltIn(entity.getBuiltIn());
        dto.setSortOrder(entity.getSortOrder());
        dto.setRemark(entity.getRemark());
        dto.setUpdatedAt(entity.getUpdatedAt());
        return dto;
    }

    /**
     * 值类型 → 中文名
     * <p>
     * 界面据此决定编辑控件：INT/DECIMAL 用数字框、BOOLEAN 用开关、其余用文本框。
     *
     * @param valueType 值类型
     * @return 中文名
     */
    public static String valueTypeName(String valueType) {
        if (valueType == null) {
            return "文本";
        }
        return switch (valueType) {
            case SystemConfig.TYPE_INT -> "整数";
            case SystemConfig.TYPE_DECIMAL -> "小数";
            case SystemConfig.TYPE_BOOLEAN -> "布尔";
            default -> "文本";
        };
    }
}
