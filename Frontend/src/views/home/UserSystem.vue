<template>
  <!-- ===================================================================
       系统用户 (UserSystem.vue) —— 用户管理 / 系统用户
       自上而下四块内容：
       ① 搜索栏 search-bar   用户名 / 真实姓名 / 角色 / 状态 + 重置
       ② 提示条 tip-bar      说明「系统用户 ≠ 会员」以及最后一个管理员的保护
       ③ 用户表格 user-table 用户名、姓名、电话、角色、状态、创建时间、操作
       ④ 弹窗区
          · 新增/编辑用户 form-dialog
          · 重置密码 password-dialog
       =================================================================== -->
  <div class="user-system">
    <!-- ============ ① 搜索栏 ============ -->
    <el-card shadow="never" class="search-card">
      <el-form :model="query" inline class="search-form" @submit.prevent="handleSearch">
        <el-form-item label="用户名">
          <el-input
            v-model="query.username"
            placeholder="支持模糊查询"
            clearable
            style="width: 160px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>

        <el-form-item label="真实姓名">
          <el-input
            v-model="query.realName"
            placeholder="支持模糊查询"
            clearable
            style="width: 150px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>

        <el-form-item label="角色">
          <el-select v-model="query.role" placeholder="全部角色" clearable style="width: 140px">
            <el-option
              v-for="item in roleOptions"
              :key="item.role"
              :label="item.roleName"
              :value="item.role"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 130px">
            <el-option
              v-for="item in STATUS_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :icon="Search" @click="handleSearch">查询</el-button>
          <el-button :icon="Refresh" @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- ============ ② 提示条 ============ -->
    <el-alert type="info" :closable="false" show-icon class="tip-bar">
      <template #title>
        此处的「系统用户」是能登录本后台的操作人员；租车客户请到
        <router-link to="/home/user/member" class="tip-link">会员管理</router-link>
        维护。系统会始终保留至少一名启用状态的管理员。
      </template>
    </el-alert>

    <!-- ============ ③ 用户表格 ============ -->
    <el-card shadow="never" class="table-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">系统用户列表</span>
          <el-button type="primary" :icon="Plus" @click="openCreate">新增用户</el-button>
        </div>
      </template>

      <el-table
        v-loading="loading"
        :data="tableData"
        border
        stripe
        empty-text="暂无用户数据"
        style="width: 100%"
      >
        <el-table-column prop="username" label="用户名" width="150" fixed />

        <el-table-column label="真实姓名" width="130">
          <template #default="{ row }">
            <span>{{ row.realName || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="联系电话" width="140">
          <template #default="{ row }">
            <span>{{ row.phone || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="角色" width="115" align="center">
          <template #default="{ row }">
            <!-- 管理员用醒目色，便于一眼看出权限分布 -->
            <el-tag :type="row.role === 'ADMIN' ? 'danger' : 'info'" effect="light">
              {{ row.roleName || row.role }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'" effect="light">
              {{ row.statusName || (row.status === 1 ? '启用' : '禁用') }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="创建时间" width="170" align="center">
          <template #default="{ row }">
            <span>{{ formatDateTime(row.createdAt) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="250" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="warning" @click="openResetPassword(row)">重置密码</el-button>
            <el-button link :type="row.status === 1 ? 'info' : 'success'" @click="handleToggleStatus(row)">
              {{ row.status === 1 ? '禁用' : '启用' }}
            </el-button>
            <el-button link type="danger" @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- ============ 分页 ============ -->
      <div class="pagination-box">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.size"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          background
          @change="handlePageChange"
        />
      </div>
    </el-card>

    <!-- ============ ④-1 新增 / 编辑 ============ -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.isEdit ? '编辑用户' : '新增用户'"
      width="540px"
      :close-on-click-modal="false"
      @closed="resetForm"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="94px">
        <el-form-item label="用户名" prop="username">
          <el-input
            v-model="form.username"
            placeholder="登录账号，全局唯一"
            maxlength="50"
          />
        </el-form-item>

        <!-- 编辑时不显示密码：改密码走独立的「重置密码」，避免误改把人锁在门外 -->
        <el-form-item v-if="!dialog.isEdit" label="初始密码" prop="password">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            placeholder="至少 6 位"
            maxlength="72"
          />
        </el-form-item>

        <el-form-item label="真实姓名" prop="realName">
          <el-input v-model="form.realName" placeholder="如 张三" maxlength="50" />
        </el-form-item>

        <el-form-item label="联系电话" prop="phone">
          <el-input v-model="form.phone" placeholder="可留空" maxlength="20" />
        </el-form-item>

        <el-form-item label="角色" prop="role">
          <el-select v-model="form.role" style="width: 100%">
            <el-option
              v-for="item in roleOptions"
              :key="item.role"
              :label="item.roleName"
              :value="item.role"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="状态" prop="status">
          <el-radio-group v-model="form.status">
            <el-radio :value="1">启用</el-radio>
            <el-radio :value="0">禁用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>

    <!-- ============ ④-2 重置密码 ============ -->
    <el-dialog
      v-model="pwdDialog.visible"
      title="重置密码"
      width="440px"
      :close-on-click-modal="false"
    >
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        class="dialog-alert"
        :title="`将为用户「${pwdDialog.username}」设置新密码，重置后需用新密码登录`"
      />
      <el-form ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" label-width="94px">
        <el-form-item label="新密码" prop="password">
          <el-input
            v-model="pwdForm.password"
            type="password"
            show-password
            placeholder="至少 6 位"
            maxlength="72"
          />
        </el-form-item>
        <el-form-item label="确认密码" prop="confirmPassword">
          <el-input
            v-model="pwdForm.confirmPassword"
            type="password"
            show-password
            placeholder="再次输入新密码"
            maxlength="72"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pwdDialog.visible = false">取消</el-button>
        <el-button type="warning" :loading="pwdDialog.submitting" @click="handleResetPassword">
          确认重置
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 常量与格式化工具
   ② 查询条件、列表加载、字典
   ③ 新增 / 编辑
   ④ 重置密码
   ⑤ 状态切换 / 删除
   ⑥ errorMessage：统一解析后端 {code, message}
   ================================================== */
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Plus } from '@element-plus/icons-vue'
import {
  pageUsers,
  addUser,
  updateUser,
  resetUserPassword,
  changeUserStatus,
  deleteUser,
  listUserRoles
} from '../../api/user.js'

/* ---------- ① 常量与格式化 ---------- */
// 与后端 User.STATUS_* 保持一致：1=启用 0=禁用
const STATUS_OPTIONS = [
  { value: 1, label: '启用' },
  { value: 0, label: '禁用' }
]

const statusLabel = (status) =>
  STATUS_OPTIONS.find((item) => item.value === status)?.label || '未知'

/* 创建时间格式化：后端为 LocalDateTime，序列化成 2024-09-25T23:40:34 形式 */
const formatDateTime = (value) => {
  if (!value) return '—'
  return String(value).replace('T', ' ').slice(0, 19)
}

/* 密码长度下限，与后端 MIN_PASSWORD_LENGTH 一致 */
const MIN_PASSWORD_LENGTH = 6

/* ---------- ② 查询条件 / 列表 / 字典 ---------- */
const query = reactive({
  page: 1,
  size: 10,
  username: '',
  realName: '',
  role: null,
  status: null
})

const tableData = ref([])
const total = ref(0)
const loading = ref(false)
const roleOptions = ref([])

const loadData = async () => {
  loading.value = true
  try {
    const { data } = await pageUsers({
      page: query.page,
      size: query.size,
      username: query.username || undefined,
      realName: query.realName || undefined,
      role: query.role || undefined,
      status: query.status ?? undefined
    })
    tableData.value = data.list || []
    total.value = data.total || 0
  } catch (error) {
    tableData.value = []
    total.value = 0
    ElMessage.error(errorMessage(error, '用户列表加载失败'))
  } finally {
    loading.value = false
  }
}

const loadRoles = async () => {
  try {
    const { data } = await listUserRoles()
    roleOptions.value = data || []
  } catch (error) {
    ElMessage.error(errorMessage(error, '角色字典加载失败'))
  }
}

const handleSearch = () => {
  query.page = 1
  loadData()
}

const handleReset = () => {
  query.username = ''
  query.realName = ''
  query.role = null
  query.status = null
  query.page = 1
  loadData()
}

const handlePageChange = (page) => {
  query.page = page
  loadData()
}

/* ---------- ③ 新增 / 编辑 ---------- */
const formRef = ref(null)
const submitting = ref(false)

const dialog = reactive({
  visible: false,
  isEdit: false,
  id: null
})

const createEmptyForm = () => ({
  username: '',
  password: '',
  realName: '',
  phone: '',
  role: 'STAFF',
  status: 1
})

const form = reactive(createEmptyForm())

const rules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { max: 50, message: '用户名不能超过 50 个字符', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入初始密码', trigger: 'blur' },
    {
      min: MIN_PASSWORD_LENGTH,
      message: `密码长度不能少于 ${MIN_PASSWORD_LENGTH} 位`,
      trigger: 'blur'
    }
  ],
  role: [{ required: true, message: '请选择角色', trigger: 'change' }]
}

const openCreate = () => {
  resetForm()
  dialog.isEdit = false
  dialog.id = null
  dialog.visible = true
}

const openEdit = (row) => {
  resetForm()
  dialog.isEdit = true
  dialog.id = row.id
  Object.assign(form, {
    username: row.username ?? '',
    password: '',
    realName: row.realName ?? '',
    phone: row.phone ?? '',
    role: row.role ?? 'STAFF',
    status: row.status ?? 1
  })
  dialog.visible = true
}

const resetForm = () => {
  formRef.value?.clearValidate()
  Object.assign(form, createEmptyForm())
}

const handleSubmit = async () => {
  try {
    await formRef.value.validate()
  } catch {
    return
  }

  submitting.value = true
  try {
    if (dialog.isEdit) {
      // 编辑不提交密码：密码走独立重置接口
      const { username, realName, phone, role, status } = form
      await updateUser(dialog.id, {
        username,
        realName: realName || null,
        phone: phone || null,
        role,
        status
      })
      ElMessage.success('用户信息已更新')
    } else {
      await addUser({
        username: form.username,
        password: form.password,
        realName: form.realName || null,
        phone: form.phone || null,
        role: form.role,
        status: form.status
      })
      ElMessage.success('用户新增成功')
    }
    dialog.visible = false
    loadData()
  } catch (error) {
    ElMessage.error(errorMessage(error, dialog.isEdit ? '保存失败' : '新增失败'))
  } finally {
    submitting.value = false
  }
}

/* ---------- ④ 重置密码 ---------- */
const pwdFormRef = ref(null)
const pwdDialog = reactive({ visible: false, submitting: false, id: null, username: '' })
const pwdForm = reactive({ password: '', confirmPassword: '' })

const pwdRules = {
  password: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    {
      min: MIN_PASSWORD_LENGTH,
      message: `密码长度不能少于 ${MIN_PASSWORD_LENGTH} 位`,
      trigger: 'blur'
    }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (rule, value, callback) => {
        if (value !== pwdForm.password) {
          callback(new Error('两次输入的密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
}

const openResetPassword = (row) => {
  pwdFormRef.value?.clearValidate()
  pwdDialog.id = row.id
  pwdDialog.username = row.username
  Object.assign(pwdForm, { password: '', confirmPassword: '' })
  pwdDialog.visible = true
}

const handleResetPassword = async () => {
  try {
    await pwdFormRef.value.validate()
  } catch {
    return
  }
  pwdDialog.submitting = true
  try {
    await resetUserPassword(pwdDialog.id, pwdForm.password)
    ElMessage.success('密码已重置，请通知该用户使用新密码登录')
    pwdDialog.visible = false
  } catch (error) {
    ElMessage.error(errorMessage(error, '重置失败'))
  } finally {
    pwdDialog.submitting = false
  }
}

/* ---------- ⑤ 状态切换 / 删除 ---------- */
const handleToggleStatus = async (row) => {
  const target = row.status === 1 ? 0 : 1
  try {
    await changeUserStatus(row.id, target)
    ElMessage.success(`已${statusLabel(target)}用户「${row.username}」`)
    loadData()
  } catch (error) {
    // 例如「最后一名管理员」被拒，后端会给出明确原因，直接展示
    ElMessage.error(errorMessage(error, '操作失败'))
  }
}

const handleDelete = (row) => {
  ElMessageBox.confirm(
    `确定删除用户「${row.username}」吗？删除后不可恢复。`,
    '提示',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
  )
    .then(async () => {
      try {
        await deleteUser(row.id)
        ElMessage.success('删除成功')
        if (tableData.value.length === 1 && query.page > 1) {
          query.page -= 1
        }
        loadData()
      } catch (error) {
        ElMessage.error(errorMessage(error, '删除失败'))
      }
    })
    .catch(() => {})
}

/* ---------- ⑥ 错误信息解析 ---------- */
const errorMessage = (error, fallback) => {
  if (error.response) {
    return error.response.data?.message || fallback
  }
  return '无法连接服务器，请检查后端是否启动'
}

/* ---------- 初始化 ---------- */
onMounted(() => {
  loadRoles()
  loadData()
})
</script>

<style scoped>
.user-system {
  max-width: 1400px;
  margin: 0 auto;
}

/* ---------- ① 搜索栏 ---------- */
.search-card :deep(.el-card__body) {
  padding-bottom: 2px;
}

.search-form :deep(.el-form-item) {
  margin-bottom: 16px;
}

/* ---------- ② 提示条 ---------- */
.tip-bar {
  margin-top: 16px;
}

.tip-link {
  color: #409eff;
  text-decoration: none;
}

.tip-link:hover {
  text-decoration: underline;
}

/* ---------- ③ 表格 ---------- */
.table-card {
  margin-top: 16px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-title {
  font-weight: 600;
  color: #303133;
}

.pagination-box {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

/* ---------- ④ 弹窗 ---------- */
.dialog-alert {
  margin-bottom: 16px;
}

.table-card :deep(.el-table .cell .el-button + .el-button) {
  margin-left: 8px;
}
</style>
