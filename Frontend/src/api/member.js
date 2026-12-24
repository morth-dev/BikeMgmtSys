import axios from 'axios'

/**
 * 会员管理专用请求实例
 * 与 bike.js 同配置（5 秒超时足够：都是数据库查询，不调用大模型）
 */
const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 5000
})

/* ===================== 会员（/api/member） ===================== */

/**
 * 会员分页 + 多条件查询
 * @param {Object} params { page, size, keyword, level, status }
 *        keyword 一个输入框同时模糊匹配 姓名/手机号/身份证号
 */
export function pageMembers(params) {
    return request.get('/api/member/page', { params })
}

/** 会员详情 */
export function getMember(id) {
    return request.get(`/api/member/${id}`)
}

/** 全部正常状态会员（预留：租借模块选择租车人时使用） */
export function listActiveMembers() {
    return request.get('/api/member/active')
}

/** 会员统计（统计条） */
export function getMemberStats() {
    return request.get('/api/member/stats')
}

/**
 * 新增会员
 * 注意：押金/累计消费/等级不接受手工指定（由租借业务驱动）
 * @param {Object} data { name, phone, idCard, gender, joinDate, remark }
 */
export function addMember(data) {
    return request.post('/api/member', data)
}

/** 编辑会员档案（同样不能改押金/消费/等级） */
export function updateMember(id, data) {
    return request.put(`/api/member/${id}`, data)
}

/** 切换会员状态（1正常 0停用） */
export function changeMemberStatus(id, status) {
    return request.put(`/api/member/${id}/status`, null, { params: { status } })
}

/** 删除会员（有租借记录的会员会被外键拦截，应改为停用） */
export function deleteMember(id) {
    return request.delete(`/api/member/${id}`)
}

/* ===================== 字典数据源 ===================== */

/** 等级字典 */
export function listMemberLevels() {
    return request.get('/api/member/levels')
}

/** 性别字典 */
export function listMemberGenders() {
    return request.get('/api/member/genders')
}

/** 会员状态字典 */
export function listMemberStatusOptions() {
    return request.get('/api/member/status-options')
}
