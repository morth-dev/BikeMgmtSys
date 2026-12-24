import axios from 'axios'

/**
 * 系统设置专用请求实例
 * 与其它 api 模块同配置（5 秒超时足够：都是数据库读写，不调用大模型）
 */
const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 5000
})

/* ===================== 配置读取 ===================== */

/**
 * 全部配置（按分组 + 排序号）
 * 设置页按分组分区渲染用
 */
export function listConfigs() {
    return request.get('/api/config/list')
}

/**
 * 配置分页查询
 * @param {Object} params { page, size, keyword, group }
 */
export function pageConfigs(params) {
    return request.get('/api/config/page', { params })
}

/** 配置详情 */
export function getConfig(id) {
    return request.get(`/api/config/${id}`)
}

/* ===================== 配置写入 ===================== */

/**
 * 新增自定义配置
 * @param {Object} data { configKey, configValue, configName, configGroup,
 *                        valueType, unit, defaultValue, remark }
 */
export function addConfig(data) {
    return request.post('/api/config', data)
}

/**
 * 编辑配置
 * 注意：configKey 不可修改（业务代码按它取值）
 */
export function updateConfig(id, data) {
    return request.put(`/api/config/${id}`, data)
}

/**
 * 批量保存配置值（设置页「保存全部」）
 * 后端在同一事务内处理：任意一项校验失败则整体回滚
 * @param {Array} items [{ configKey, configValue }]
 */
export function batchUpdateConfigs(items) {
    return request.put('/api/config/batch', items)
}

/** 恢复出厂默认值 */
export function restoreConfigDefault(id) {
    return request.put(`/api/config/${id}/restore`)
}

/** 删除自定义配置（内置配置会被后端拒绝） */
export function deleteConfig(id) {
    return request.delete(`/api/config/${id}`)
}

/* ===================== 字典数据源 ===================== */

/** 分组字典 */
export function listConfigGroups() {
    return request.get('/api/config/groups')
}

/** 值类型字典 */
export function listValueTypes() {
    return request.get('/api/config/value-types')
}
