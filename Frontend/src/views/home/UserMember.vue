<template>
  <!-- ===================================================================
       会员管理 (UserMember.vue) —— 用户管理 / 会员管理
       自上而下四块内容：
       ① 搜索栏 search-bar   关键字(姓名/手机/身份证) / 等级 / 状态 + 重置
       ② 统计条 stat-bar     总会员 / 正常 / 停用 / 金卡 / 银卡
       ③ 会员表格 member-table 姓名、手机、身份证、性别、等级、押金、
                              累计消费、状态、入会日期、备注、操作
       ④ 新增/编辑弹窗 form-dialog
       =================================================================== -->
  <div class="user-member">
    <!-- ============ ① 搜索栏 ============ -->
    <el-card shadow="never" class="search-card">
      <el-form :model="query" inline class="search-form" @submit.prevent="handleSearch">
        <el-form-item label="关键字">
          <el-input
            v-model="query.keyword"
            placeholder="姓名 / 手机号 / 身份证号"
            clearable
            style="width: 230px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>

        <el-form-item label="会员等级">
          <el-select v-model="query.level" placeholder="全部等级" clearable style="width: 140px">
            <el-option
              v-for="item in levelOptions"
              :key="item.level"
              :label="item.levelName"
              :value="item.level"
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

    <!-- ============ ② 统计条 ============ -->
    <div class="stat-bar">
      <div
        v-for="item in statItems"
        :key="item.key"
        class="stat-item"
        :class="{ 'stat-item--active': item.active }"
        @click="item.onClick()"
      >
        <span class="stat-dot" :style="{ background: item.color }" />
        <span class="stat-label">{{ item.label }}</span>
        <span class="stat-value">{{ item.value }}</span>
      </div>
    </div>

    <!-- ============ ③ 会员表格 ============ -->
    <el-card shadow="never" class="table-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">会员列表</span>
          <el-button type="primary" :icon="Plus" @click="openCreate">新增会员</el-button>
        </div>
      </template>

      <el-table
        v-loading="loading"
        :data="tableData"
        border
        stripe
        empty-text="暂无会员数据"
        style="width: 100%"
      >
        <el-table-column prop="name" label="姓名" width="110" fixed />

        <el-table-column prop="phone" label="手机号" width="130" />

        <el-table-column label="身份证号" width="180">
          <template #default="{ row }">
            <!-- 身份证号脱敏展示：仅在页面上遮蔽，原始值仍由后端返回，
                 便于核对；避免后台截图/他人路过时泄露完整证件号 -->
            <span :title="row.idCard || ''">{{ maskIdCard(row.idCard) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="性别" width="70" align="center">
          <template #default="{ row }">
            <span>{{ row.genderName || '未知' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="等级" width="105" align="center">
          <template #default="{ row }">
            <el-tag :type="levelTagType(row.level)" effect="light">
              {{ row.levelName || '普通会员' }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="押金(元)" width="100" align="right">
          <template #default="{ row }">
            <span>{{ formatMoney(row.deposit) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="累计消费(元)" width="120" align="right">
          <template #default="{ row }">
            <span class="spent">{{ formatMoney(row.totalSpent) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'" effect="light">
              {{ row.statusName || (row.status === 1 ? '正常' : '停用') }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="入会日期" width="115" align="center">
          <template #default="{ row }">
            <span>{{ row.joinDate || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="备注" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.remark || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link type="warning" @click="handleToggleStatus(row)">
              {{ row.status === 1 ? '停用' : '启用' }}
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

    <!-- ============ ④ 新增 / 编辑弹窗 ============ -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.isEdit ? '编辑会员' : '新增会员'"
      width="560px"
      :close-on-click-modal="false"
      @closed="resetForm"
    >
      <!-- 说明押金/消费/等级为何不可填，避免用户以为界面漏了字段 -->
      <el-alert
        v-if="!dialog.isEdit"
        type="info"
        :closable="false"
        show-icon
        class="dialog-alert"
        title="押金、累计消费与会员等级由租借业务自动产生，无需手工填写"
      />

      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px">
        <el-form-item label="会员姓名" prop="name">
          <el-input v-model="form.name" placeholder="如 张伟" maxlength="50" />
        </el-form-item>

        <el-form-item label="手机号" prop="phone">
          <el-input v-model="form.phone" placeholder="11 位手机号，会员唯一标识" maxlength="11" />
        </el-form-item>

        <el-form-item label="身份证号" prop="idCard">
          <el-input
            v-model="form.idCard"
            placeholder="18 位，可留空"
            maxlength="18"
            clearable
          />
        </el-form-item>

        <el-form-item label="性别" prop="gender">
          <el-radio-group v-model="form.gender">
            <el-radio
              v-for="item in genderOptions"
              :key="item.gender"
              :value="item.gender"
            >
              {{ item.genderName }}
            </el-radio>
          </el-radio-group>
        </el-form-item>

        <el-form-item label="入会日期" prop="joinDate">
          <el-date-picker
            v-model="form.joinDate"
            type="date"
            placeholder="默认今天"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>

        <el-form-item label="备注" prop="remark">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="如 常租通勤车 / 偏好山地车"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 常量与格式化工具
   ② 查询条件、列表加载、字典
   ③ 统计条
   ④ 新增 / 编辑
   ⑤ 状态切换 / 删除
   ⑥ errorMessage：统一解析后端 {code, message}
   ================================================== */
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Plus } from '@element-plus/icons-vue'
import {
  pageMembers,
  addMember,
  updateMember,
  changeMemberStatus,
  deleteMember,
  getMemberStats,
  listMemberLevels,
  listMemberGenders
} from '../../api/member.js'

/* ---------- ① 常量与格式化 ---------- */
// 与后端 Member.STATUS_* 保持一致：1=正常 0=停用
const STATUS_OPTIONS = [
  { value: 1, label: '正常', color: '#67c23a' },
  { value: 0, label: '停用', color: '#909399' }
]

const statusLabel = (status) =>
  STATUS_OPTIONS.find((item) => item.value === status)?.label || '未知'

// 等级标签配色：金卡显眼、银卡次之、普通最淡
const levelTagType = (level) => {
  switch (level) {
    case 'GOLD':
      return 'warning'
    case 'SILVER':
      return 'info'
    default:
      return 'success'
  }
}

/* 金额展示：保留两位小数（后端返回 BigDecimal，序列化后可能是数字） */
const formatMoney = (value) => {
  if (value === null || value === undefined || value === '') return '0.00'
  return Number(value).toFixed(2)
}

/* 身份证号脱敏：保留前 6 位与后 4 位，中间以 * 代替 */
const maskIdCard = (idCard) => {
  if (!idCard) return '未登记'
  if (idCard.length <= 10) return idCard
  return `${idCard.slice(0, 6)}********${idCard.slice(-4)}`
}

/* ---------- ② 查询条件 / 列表 / 字典 ---------- */
const query = reactive({
  page: 1,
  size: 10,
  keyword: '',
  level: null,
  status: null
})

const tableData = ref([])
const total = ref(0)
const loading = ref(false)

const levelOptions = ref([])
const genderOptions = ref([])
const stats = ref({})

const loadData = async () => {
  loading.value = true
  try {
    const { data } = await pageMembers({
      page: query.page,
      size: query.size,
      keyword: query.keyword || undefined,
      level: query.level || undefined,
      status: query.status ?? undefined
    })
    tableData.value = data.list || []
    total.value = data.total || 0
  } catch (error) {
    tableData.value = []
    total.value = 0
    ElMessage.error(errorMessage(error, '会员列表加载失败'))
  } finally {
    loading.value = false
  }
}

/* 字典与统计（统一在 loadMeta 中刷新，避免多处重复请求） */
const loadMeta = async () => {
  try {
    const [levelRes, genderRes, statsRes] = await Promise.all([
      listMemberLevels(),
      listMemberGenders(),
      getMemberStats()
    ])
    levelOptions.value = levelRes.data || []
    genderOptions.value = genderRes.data || []
    stats.value = statsRes.data || {}
  } catch (error) {
    ElMessage.error(errorMessage(error, '字典数据加载失败'))
  }
}

const refreshAll = () => {
  loadData()
  loadMeta()
}

const handleSearch = () => {
  query.page = 1
  loadData()
}

const handleReset = () => {
  query.keyword = ''
  query.level = null
  query.status = null
  query.page = 1
  loadData()
}

const handlePageChange = (page) => {
  query.page = page
  loadData()
}

/* ---------- ③ 统计条 ---------- */
/* 点击「正常/停用/金卡/银卡」即按对应条件筛选，再点一次取消 */
const toggleFilter = (patch, current) => {
  if (current) {
    query.status = null
    query.level = null
    query.page = 1
    loadData()
    return
  }
  query.status = null
  query.level = null
  Object.assign(query, patch)
  query.page = 1
  loadData()
}

const statItems = computed(() => [
  {
    key: 'total',
    label: '总会员',
    value: stats.value.total ?? 0,
    color: '#409eff',
    active: query.level === null && query.status === null,
    onClick: () => {
      query.level = null
      query.status = null
      query.page = 1
      loadData()
    }
  },
  {
    key: 'normal',
    label: '正常',
    value: stats.value.normal ?? 0,
    color: '#67c23a',
    active: query.status === 1,
    onClick: () => toggleFilter({ status: 1 }, query.status === 1 && query.level === null)
  },
  {
    key: 'disabled',
    label: '停用',
    value: stats.value.disabled ?? 0,
    color: '#909399',
    active: query.status === 0,
    onClick: () => toggleFilter({ status: 0 }, query.status === 0 && query.level === null)
  },
  {
    key: 'gold',
    label: '金卡会员',
    value: stats.value.gold ?? 0,
    color: '#e6a23c',
    active: query.level === 'GOLD',
    onClick: () => toggleFilter({ level: 'GOLD' }, query.level === 'GOLD' && query.status === null)
  },
  {
    key: 'silver',
    label: '银卡会员',
    value: stats.value.silver ?? 0,
    color: '#b1b3b8',
    active: query.level === 'SILVER',
    onClick: () => toggleFilter({ level: 'SILVER' }, query.level === 'SILVER' && query.status === null)
  }
])

/* ---------- ④ 新增 / 编辑 ---------- */
const formRef = ref(null)
const submitting = ref(false)

const dialog = reactive({
  visible: false,
  isEdit: false,
  id: null
})

const createEmptyForm = () => ({
  name: '',
  phone: '',
  idCard: '',
  gender: 0,
  joinDate: new Date().toISOString().slice(0, 10),
  remark: ''
})

const form = reactive(createEmptyForm())

/* 手机号：11 位、1 开头、第二位 3-9（与后端 PHONE_PATTERN 一致） */
const PHONE_PATTERN = /^1[3-9]\d{9}$/
/* 身份证号：18 位，末位可为 X（与后端 ID_CARD_PATTERN 一致） */
const ID_CARD_PATTERN = /^\d{17}[\dXx]$/

const rules = {
  name: [
    { required: true, message: '请输入会员姓名', trigger: 'blur' },
    { max: 50, message: '姓名不能超过 50 个字符', trigger: 'blur' }
  ],
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    {
      validator: (rule, value, callback) => {
        if (value && !PHONE_PATTERN.test(value)) {
          callback(new Error('手机号格式不正确，应为 11 位数字'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ],
  idCard: [
    {
      validator: (rule, value, callback) => {
        if (value && !ID_CARD_PATTERN.test(value)) {
          callback(new Error('身份证号格式不正确，应为 18 位'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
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
    name: row.name ?? '',
    phone: row.phone ?? '',
    idCard: row.idCard ?? '',
    gender: row.gender ?? 0,
    joinDate: row.joinDate ?? '',
    remark: row.remark ?? ''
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
    // 空串归一为 null：身份证留空时传 "" 会触发后端格式校验失败
    const payload = normalize(form)
    if (dialog.isEdit) {
      await updateMember(dialog.id, payload)
      ElMessage.success('会员信息已更新')
    } else {
      await addMember(payload)
      ElMessage.success('会员新增成功')
    }
    dialog.visible = false
    refreshAll()
  } catch (error) {
    ElMessage.error(errorMessage(error, dialog.isEdit ? '保存失败' : '新增失败'))
  } finally {
    submitting.value = false
  }
}

const normalize = (source) => {
  const result = {}
  Object.entries(source).forEach(([key, value]) => {
    result[key] = typeof value === 'string' && value.trim() === '' ? null : value
  })
  return result
}

/* ---------- ⑤ 状态切换 / 删除 ---------- */
const handleToggleStatus = async (row) => {
  const target = row.status === 1 ? 0 : 1
  try {
    await changeMemberStatus(row.id, target)
    ElMessage.success(`已${statusLabel(target)}会员「${row.name}」`)
    refreshAll()
  } catch (error) {
    ElMessage.error(errorMessage(error, '操作失败'))
  }
}

const handleDelete = (row) => {
  ElMessageBox.confirm(
    `确定删除会员「${row.name}」吗？删除后不可恢复。` +
      `\n若该会员已有租借记录，建议改用「停用」以保留历史。`,
    '提示',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
  )
    .then(async () => {
      try {
        await deleteMember(row.id)
        ElMessage.success('删除成功')
        if (tableData.value.length === 1 && query.page > 1) {
          query.page -= 1
        }
        refreshAll()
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
  refreshAll()
})
</script>

<style scoped>
.user-member {
  max-width: 1500px;
  margin: 0 auto;
}

/* ---------- ① 搜索栏 ---------- */
.search-card :deep(.el-card__body) {
  padding-bottom: 2px;
}

.search-form :deep(.el-form-item) {
  margin-bottom: 16px;
}

/* ---------- ② 统计条 ---------- */
.stat-bar {
  display: flex;
  gap: 12px;
  margin-top: 16px;
  flex-wrap: wrap;
}

.stat-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 20px;
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.2s;
}

.stat-item:hover {
  border-color: #c6e2ff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.06);
}

.stat-item--active {
  border-color: #409eff;
  background: #ecf5ff;
}

.stat-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
}

.stat-label {
  color: #606266;
  font-size: 14px;
}

.stat-value {
  font-size: 20px;
  font-weight: 600;
  color: #303133;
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

/* 累计消费用橙色强调，与押金区分（前者是贡献度，后者是押金余额） */
.spent {
  color: #e6a23c;
  font-weight: 500;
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
