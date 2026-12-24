import axios from 'axios'

/**
 * 租借与归还专用请求实例
 * 与其它 api 模块同配置（5 秒超时足够：都是数据库读写，不调用大模型）
 */
const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 5000
})

/* ===================== 查询 ===================== */

/**
 * 租借记录分页查询
 * @param {Object} params { page, size, rentNo, memberName, bikeNo, status, overdueOnly }
 */
export function pageRents(params) {
    return request.get('/api/rent/page', { params })
}

/** 租借记录详情 */
export function getRent(id) {
    return request.get(`/api/rent/${id}`)
}

/**
 * 在借清单（归还管理页数据源）
 * 后端按应还时间升序返回，逾期的排在最前
 */
export function listRentingRecords() {
    return request.get('/api/rent/renting')
}

/** 某会员的租借履历 */
export function listRentsByMember(memberId) {
    return request.get(`/api/rent/member/${memberId}`)
}

/** 某辆车的租借履历 */
export function listRentsByBike(bikeId) {
    return request.get(`/api/rent/bike/${bikeId}`)
}

/**
 * 结算预览：现在归还应收多少钱
 * 后端算法与真正的归还结算完全一致，因此预览值即最终值。
 * 归还对话框据此实时展示金额，让前台在确认前就能告知会员需付多少。
 */
export function previewReturn(id) {
    return request.get(`/api/rent/${id}/preview`)
}

/* ===================== 写操作 ===================== */

/**
 * 办理租借
 * @param {Object} data { memberId, bikeId, rentHours, remark }
 */
export function rentBike(data) {
    return request.post('/api/rent', data)
}

/**
 * 归还结算
 * @param {number} id
 * @param {Object} params { waiveFee, waiveReason, remark }
 */
export function returnBike(id, params) {
    return request.put(`/api/rent/${id}/return`, null, { params })
}

/**
 * 续租：延长应还时间
 * @param {number} id
 * @param {number} hours 延长的小时数
 */
export function extendRent(id, hours) {
    return request.put(`/api/rent/${id}/extend`, null, { params: { hours } })
}

/**
 * 取消租借（误开单据时使用，不产生费用，押金全额退还）
 * @param {number} id
 * @param {string} reason 取消原因
 */
export function cancelRent(id, reason) {
    return request.put(`/api/rent/${id}/cancel`, null, { params: { reason } })
}

/* ===================== 统计与字典 ===================== */

/** 租借概览统计（含在借数、逾期数、收入、在借押金与当前费率） */
export function getRentStats() {
    return request.get('/api/rent/stats')
}

/** 状态字典 [{status, statusName}] */
export function listRentStatusOptions() {
    return request.get('/api/rent/status-options')
}
