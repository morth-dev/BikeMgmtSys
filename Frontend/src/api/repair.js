import axios from 'axios'

/**
 * 维修保养专用请求实例
 * 与 bike.js 同配置（5 秒超时足够：都是数据库查询，不调用大模型）
 */
const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 5000
})

/* ===================== 维修单（/api/repair） ===================== */

/**
 * 维修单分页 + 多条件查询
 * @param {Object} params { page, size, repairNo, bikeNo, faultType, status }
 *        条件为 null/'' 时后端自动忽略该条件
 */
export function pageRepairs(params) {
    return request.get('/api/repair/page', { params })
}

/** 维修单详情（含车辆编号/类型/品牌） */
export function getRepair(id) {
    return request.get(`/api/repair/${id}`)
}

/** 某辆车的全部维修历史（维修履历） */
export function listRepairsByBike(bikeId) {
    return request.get(`/api/repair/bike/${bikeId}`)
}

/**
 * 创建维修单
 * 副作用：车辆状态自动流转为「维修中」
 * @param {Object} data { bikeId, faultType, description, reportDate, repairman, remark }
 */
export function addRepair(data) {
    return request.post('/api/repair', data)
}

/** 编辑维修单（仅「维修中」可编辑，不影响车辆状态） */
export function updateRepair(id, data) {
    return request.put(`/api/repair/${id}`, data)
}

/**
 * 标记维修完成
 * 副作用：车辆状态自动恢复为「空闲可租」
 * @param {Object} data { cost, finishDate, repairman, remark }
 */
export function finishRepair(id, data) {
    return request.put(`/api/repair/${id}/finish`, data)
}

/**
 * 判定报废
 * 副作用：车辆状态自动流转为「已报废」（终态）
 * @param {Object} data { remark, cost, finishDate }
 */
export function scrapRepair(id, data) {
    return request.put(`/api/repair/${id}/scrap`, data)
}

/**
 * 删除维修单（语义为「取消维修」）
 * 副作用：车辆状态恢复为「空闲可租」；仅「维修中」可删除
 */
export function deleteRepair(id) {
    return request.delete(`/api/repair/${id}`)
}

/* ===================== 字典数据源 ===================== */

/** 可送修车辆下拉（仅「空闲可租」与「维修中」，含类型名称） */
export function listRepairableBikes() {
    return request.get('/api/repair/bikes')
}

/** 故障/维修类型字典 */
export function listFaultTypes() {
    return request.get('/api/repair/fault-types')
}

/** 维修单状态字典 [{ status, statusName }] */
export function listRepairStatusOptions() {
    return request.get('/api/repair/status-options')
}
