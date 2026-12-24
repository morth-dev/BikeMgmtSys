import axios from 'axios'

const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 5000
})

/**
 * 车辆分页 + 多条件查询
 * @param {Object} params { page, size, bikeNo, typeId, status, brand }
 *        条件为 null/'' 时后端自动忽略该条件
 */
export function pageBikes(params) {
    return request.get('/api/bike/page', { params })
}

/** 车辆详情（含类型名称） */
export function getBike(id) {
    return request.get(`/api/bike/${id}`)
}

/** 车辆入库（新增） */
export function addBike(data) {
    return request.post('/api/bike', data)
}

/** 编辑车辆信息 */
export function updateBike(id, data) {
    return request.put(`/api/bike/${id}`, data)
}

/** 删除车辆（仅空闲可租/维修中可删） */
export function deleteBike(id) {
    return request.delete(`/api/bike/${id}`)
}

/** 状态流转，targetStatus: 0空闲可租 1已租出 2维修中 3已报废 */
export function changeBikeStatus(id, targetStatus) {
    return request.put(`/api/bike/${id}/status`, { status: targetStatus })
}

/** 车辆类型下拉数据源 */
export function listBikeTypes() {
    return request.get('/api/bike/types')
}

/** 可租车辆列表（status=0，含类型名称），快捷租车页选择车辆用 */
export function listAvailableBikes() {
    return request.get('/api/bike/available')
}

/**
 * 地图查看页车辆数据源
 * 返回 lat/lng 均非空的车辆（含类型名称、电量、在线状态、最后上报时间）
 * 后端接口：GET /api/bike/map
 */
export function listMapBikes() {
    return request.get('/api/bike/map')
}

/**
 * 工作台统计：车辆总数 / 可租车辆数 / 四状态分布
 * @returns { total, available, items: [{ status, statusName, total }] }
 */
export function getBikeStats() {
    return request.get('/api/bike/stats/dist')
}

/** 按类型统计车辆数（类型管理页「车辆数」列） */
export function getTypeStats() {
    return request.get('/api/bike-type/stats')
}

/* ===================== 车辆类型管理（/api/bike-type） ===================== */

/** 类型列表（类型管理页表格数据源） */
export function listTypes() {
    return request.get('/api/bike-type')
}

/** 新增类型 */
export function addType(data) {
    return request.post('/api/bike-type', data)
}

/** 编辑类型 */
export function updateType(id, data) {
    return request.put(`/api/bike-type/${id}`, data)
}

/** 删除类型（该类型下仍有车辆时后端会拒绝） */
export function deleteType(id) {
    return request.delete(`/api/bike-type/${id}`)
}
