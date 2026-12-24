package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.SystemConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

/**
 * 系统配置数据访问层
 * <p>
 * 配置表数据量极小（十几条），但在租借/等级评定等路径上会被频繁读取，
 * 因此这里只提供按键取单条的精确查询，不做 N+1 式的遍历。
 */
public interface SystemConfigRepository extends JpaRepository<SystemConfig, Long>,
        JpaSpecificationExecutor<SystemConfig> {

    /**
     * 按配置键查询
     *
     * @param configKey 配置键
     * @return 配置（可能为空）
     */
    Optional<SystemConfig> findByConfigKey(String configKey);

    /**
     * 判断配置键是否已存在（新增时校验唯一性）
     *
     * @param configKey 配置键
     * @return 是否存在
     */
    boolean existsByConfigKey(String configKey);

    /**
     * 判断配置键是否被其它记录占用（编辑时排除自身）
     *
     * @param configKey 配置键
     * @param id        排除的 ID
     * @return 是否被占用
     */
    boolean existsByConfigKeyAndIdNot(String configKey, Long id);

    /**
     * 全部配置，按分组 + 排序号升序
     * <p>
     * 排序放在 SQL 层而非 Java 层，避免每次取配置都在内存里重排。
     *
     * @return 配置列表
     */
    List<SystemConfig> findAllByOrderBySortOrderAscIdAsc();

    /**
     * 按分组查询
     *
     * @param configGroup 分组名
     * @return 配置列表
     */
    List<SystemConfig> findByConfigGroupOrderBySortOrderAscIdAsc(String configGroup);

    /**
     * 内置配置数量（用于启动自愈时判断是否需要初始化）
     *
     * @return 数量
     */
    long countByBuiltInTrue();
}
