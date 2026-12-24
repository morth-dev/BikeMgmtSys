package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.dto.PageResult;
import com.bikesys.bikemgmtsys.dto.SystemConfigDTO;
import com.bikesys.bikemgmtsys.entity.SystemConfig;
import com.bikesys.bikemgmtsys.service.SystemConfigService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 系统配置控制器
 * <p>
 * 归属「系统设置」页（/home/settings）。
 * <p>
 * 路径用 /api/config 而非 /api/settings：前者是这个资源本身的名称
 * （配置项），后者是页面名称。资源名跟着数据走，页面改名时接口不用动。
 */
@RestController
@RequestMapping("/api/config")
// 解决前端跨域问题
@CrossOrigin(origins = "http://localhost:5173")
public class SystemConfigController {

    private final SystemConfigService configService;

    public SystemConfigController(SystemConfigService configService) {
        this.configService = configService;
    }

    // ==================================================================
    // 查
    // ==================================================================

    /**
     * 配置分页查询
     * <p>
     * GET /api/config/page?page=1&size=10&keyword=&group=
     *
     * @param page    页码
     * @param size    每页条数
     * @param keyword 关键字（配置键 / 配置名称 模糊）
     * @param group   分组（精确）
     * @return 分页结果
     */
    @GetMapping("/page")
    public PageResult<SystemConfigDTO> page(@RequestParam(defaultValue = "1") int page,
                                            @RequestParam(defaultValue = "10") int size,
                                            @RequestParam(required = false) String keyword,
                                            @RequestParam(required = false) String group) {
        return configService.pageConfigs(page, size, keyword, group);
    }

    /**
     * 全部配置（设置页按分组渲染）
     * <p>
     * GET /api/config/list
     *
     * @return 配置列表
     */
    @GetMapping("/list")
    public List<SystemConfigDTO> list() {
        return configService.listAll();
    }

    /**
     * 配置详情
     * <p>
     * GET /api/config/{id}
     *
     * @param id 配置 ID
     * @return 配置展示对象
     */
    @GetMapping("/{id}")
    public SystemConfigDTO detail(@PathVariable Long id) {
        return configService.getConfigById(id);
    }

    // ==================================================================
    // 增 / 改 / 删
    // ==================================================================

    /**
     * 新增自定义配置
     * <p>
     * POST /api/config
     *
     * @param config 配置信息
     * @return 新建配置展示对象
     */
    @PostMapping
    public SystemConfigDTO add(@RequestBody SystemConfig config) {
        return configService.addConfig(config);
    }

    /**
     * 编辑配置
     * <p>
     * PUT /api/config/{id}
     *
     * @param id     配置 ID
     * @param config 待更新字段
     * @return 更新后的展示对象
     */
    @PutMapping("/{id}")
    public SystemConfigDTO update(@PathVariable Long id, @RequestBody SystemConfig config) {
        return configService.updateConfig(id, config);
    }

    /**
     * 恢复出厂默认值
     * <p>
     * PUT /api/config/{id}/restore
     *
     * @param id 配置 ID
     * @return 恢复后的展示对象
     */
    @PutMapping("/{id}/restore")
    public SystemConfigDTO restore(@PathVariable Long id) {
        return configService.restoreDefault(id);
    }

    /**
     * 批量保存配置值（设置页「保存全部」）
     * <p>
     * PUT /api/config/batch
     *
     * @param items [{configKey, configValue}]
     * @return 更新条数
     */
    @PutMapping("/batch")
    public Map<String, Object> batchUpdate(@RequestBody List<Map<String, String>> items) {
        int updated = configService.batchUpdateValues(items);
        return Map.of("updated", updated);
    }

    /**
     * 删除自定义配置（内置配置会被拒绝）
     * <p>
     * DELETE /api/config/{id}
     *
     * @param id 配置 ID
     */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable Long id) {
        configService.deleteConfig(id);
    }

    // ==================================================================
    // 字典
    // ==================================================================

    /**
     * 分组字典（设置页分区导航）
     * <p>
     * GET /api/config/groups
     *
     * @return 分组名列表
     */
    @GetMapping("/groups")
    public List<String> groups() {
        return configService.listGroups();
    }

    /**
     * 值类型字典
     * <p>
     * GET /api/config/value-types
     *
     * @return [{valueType, valueTypeName}]
     */
    @GetMapping("/value-types")
    public List<Map<String, String>> valueTypes() {
        return configService.listValueTypes();
    }
}
