import axios from 'axios'

const request = axios.create({
    baseURL: 'http://localhost:8080',
    timeout: 5000
})

/* ===================== 登录 / 注册（既有契约） ===================== */

/**
 * 用户注册
 * 后端保持兼容：只需 username + password，其余字段有默认值
 */
export function register(data) {
    return request.post('/api/user/register', data)
}

/**
 * 用户登录
 * 返回体不含 password（后端已剔除），可安全写入 localStorage
 */
export function login(data) {
    return request.post('/api/user/login', data)
}

/* ===================== 系统用户管理（user/system 页） ===================== */

/**
 * 系统用户分页 + 多条件查询
 * @param {Object} params { page, size, username, realName, role, status }
 */
export function pageUsers(params) {
    return request.get('/api/user/page', { params })
}

/** 用户详情 */
export function getUser(id) {
    return request.get(`/api/user/${id}`)
}

/**
 * 新增系统用户
 * @param {Object} data { username, password, realName, phone, role, status }
 */
export function addUser(data) {
    return request.post('/api/user', data)
}

/**
 * 编辑系统用户
 * 注意：不含密码，改密码走 resetUserPassword
 */
export function updateUser(id, data) {
    return request.put(`/api/user/${id}`, data)
}

/** 重置密码（管理员为他人改密） */
export function resetUserPassword(id, password) {
    return request.put(`/api/user/${id}/password`, { password })
}

/** 切换启用 / 禁用（1启用 0禁用） */
export function changeUserStatus(id, status) {
    return request.put(`/api/user/${id}/status`, null, { params: { status } })
}

/** 删除系统用户（最后一个启用管理员会被后端拒绝） */
export function deleteUser(id) {
    return request.delete(`/api/user/${id}`)
}

/* ===================== 字典数据源 ===================== */

/** 角色字典 */
export function listUserRoles() {
    return request.get('/api/user/roles')
}

/** 用户状态字典 */
export function listUserStatusOptions() {
    return request.get('/api/user/status-options')
}
