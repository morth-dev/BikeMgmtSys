<template>
  <!-- ===================================================================
       车辆列表 (BikeList.vue) —— 车辆管理 / 车辆列表
       自上而下四块内容：
       ① 搜索栏 search-bar  编号 / 类型 / 状态 / 品牌 四条件组合 + 重置 + 车辆入库
       ② 车辆表格 bike-table 编号、类型、品牌、状态标签、位置、入库日期、备注、操作
       ③ 分页 pagination     总数 + 页码切换
       ④ 新增/编辑弹窗 form-dialog（复用同一表单，“车辆入库”与“编辑”共用）
       =================================================================== -->
  <div class="bike-list">
    <!-- ============ ① 搜索栏 ============ -->
    <el-card shadow="never" class="search-card">
      <el-form :model="query" inline class="search-form" @submit.prevent="handleSearch">
        <el-form-item label="车辆编号">
          <el-input
            v-model="query.bikeNo"
            placeholder="支持模糊查询"
            clearable
            style="width: 160px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>

        <el-form-item label="车辆类型">
          <el-select v-model="query.typeId" placeholder="全部类型" clearable style="width: 140px">
            <el-option
              v-for="type in typeOptions"
              :key="type.id"
              :label="type.name"
              :value="type.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="车辆状态">
          <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 140px">
            <el-option
              v-for="item in STATUS_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="品牌">
          <el-input
            v-model="query.brand"
            placeholder="支持模糊查询"
            clearable
            style="width: 140px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :icon="Search" @click="handleSearch">查询</el-button>
          <el-button :icon="Refresh" @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- ============ ② 车辆表格 ============ -->
    <el-card shadow="never" class="table-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">车辆列表</span>
          <el-button type="primary" :icon="Plus" @click="openCreate">车辆入库</el-button>
        </div>
      </template>

      <el-table
        v-loading="loading"
        :data="tableData"
        border
        stripe
        empty-text="暂无车辆数据"
        style="width: 100%"
      >
        <el-table-column prop="bikeNo" label="车辆编号" width="130" fixed />
        <el-table-column label="车辆类型" width="110">
          <template #default="{ row }">
            <span>{{ row.typeName || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="品牌" width="100">
          <template #default="{ row }">
            <span>{{ row.brand || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" effect="light">
              {{ statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="停放位置" width="120">
          <template #default="{ row }">
            <span>{{ row.location || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="入库日期" width="120">
          <template #default="{ row }">
            <span>{{ row.purchaseDate || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="备注" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.remark || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="210" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="row.status === 3" @click="openEdit(row)">
              编辑
            </el-button>

            <!-- 状态流转：只列出流转机允许的目标状态，无可用流转时按钮禁用 -->
            <el-dropdown
              trigger="click"
              :disabled="!nextStatuses(row.status).length"
              @command="(cmd) => handleChangeStatus(row, cmd)"
            >
              <el-button link type="warning" :disabled="!nextStatuses(row.status).length">
                状态流转<el-icon class="el-icon--right"><ArrowDown /></el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item
                    v-for="item in nextStatuses(row.status)"
                    :key="item.value"
                    :command="item.value"
                  >
                    {{ item.label }}
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>

            <el-button
              link
              type="danger"
              :disabled="row.status === 1 || row.status === 3"
              @click="handleDelete(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- ============ ③ 分页 ============ -->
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
      :title="dialog.isEdit ? '编辑车辆' : '车辆入库'"
      width="560px"
      :close-on-click-modal="false"
      @closed="resetForm"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="88px">
        <el-form-item label="车辆编号" prop="bikeNo">
          <el-input v-model="form.bikeNo" placeholder="如 B20240001，全局唯一" maxlength="50" />
        </el-form-item>

        <el-form-item label="车辆类型" prop="typeId">
          <el-select v-model="form.typeId" placeholder="请选择车辆类型" style="width: 100%">
            <el-option
              v-for="type in typeOptions"
              :key="type.id"
              :label="type.name"
              :value="type.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="品牌" prop="brand">
          <el-input v-model="form.brand" placeholder="如 捷安特 / 永久 / 凤凰" maxlength="50" />
        </el-form-item>

        <!-- 状态仅在入库时可选（编辑状态请走“状态流转”，保证流转合法） -->
        <el-form-item v-if="!dialog.isEdit" label="车辆状态" prop="status">
          <el-select v-model="form.status" style="width: 100%">
            <el-option
              v-for="item in CREATE_STATUS_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="停放位置" prop="location">
          <el-input v-model="form.location" placeholder="如 1号停车点" maxlength="100" />
        </el-form-item>

        <el-form-item label="入库日期" prop="purchaseDate">
          <el-date-picker
            v-model="form.purchaseDate"
            type="date"
            placeholder="选择日期"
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
            placeholder="可记录车况、颜色等"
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
   ① 常量：STATUS_OPTIONS 状态字典、TRANSITIONS 状态流转机（与后端保持一致）
   ② 查询条件 query + 列表数据 tableData + 分页 total
   ③ loadData / handleSearch / handleReset：列表加载与条件操作
   ④ openCreate / openEdit / handleSubmit：弹窗表单
   ⑤ handleDelete / handleChangeStatus：删除与状态流转
   ⑥ errorMessage：统一解析后端 {code, message} 结构
   ================================================== */
import { ref, reactive, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Plus, ArrowDown } from '@element-plus/icons-vue'
import {
  pageBikes,
  addBike,
  updateBike,
  deleteBike,
  changeBikeStatus,
  listBikeTypes
} from '../../api/bike.js'

/* ---------- ① 状态字典与流转机 ---------- */
// 与 bike.sql / 后端 BikeService 保持一致：
// 0=空闲可租 1=已租出 2=维修中 3=已报废
const STATUS_OPTIONS = [
  { value: 0, label: '空闲可租' },
  { value: 1, label: '已租出' },
  { value: 2, label: '维修中' },
  { value: 3, label: '已报废' }
]

// 前端只暴露合法流转项，避免用户点到必然被后端拒绝的操作
//   0 → 1 租出 / 2 送修      1 → 0 归还
//   2 → 0 修复 / 3 报废判定  3 → 终态
const TRANSITIONS = {
  0: [1, 2],
  1: [0],
  2: [0, 3],
  3: []
}

// 入库时可选的状态：只能录入“刚买来可用”或“带病入库送修”的车。
// 「已租出」必须由租借业务产生，「已报废」必须由流转机判定，都不能凭空新建。
const CREATE_STATUS_OPTIONS = STATUS_OPTIONS.filter((item) => item.value === 0 || item.value === 2)

const statusLabel = (status) =>
  STATUS_OPTIONS.find((item) => item.value === status)?.label || '未知'

const statusTagType = (status) => {
  switch (status) {
    case 0:
      return 'success'
    case 1:
      return 'warning'
    case 2:
      return 'info'
    case 3:
      return 'danger'
    default:
      return 'info'
  }
}

// 当前状态下允许流转到的目标状态（转为下拉项）
const nextStatuses = (status) =>
  (TRANSITIONS[status] || []).map((value) => ({
    value,
    label: `变更为「${statusLabel(value)}」`
  }))

/* ---------- ② 查询条件 / 列表数据 ---------- */
const route = useRoute()

// 支持从「车辆类型」页点击「N 辆」跳转过来，带着 typeId 直接按该类型过滤
// （路由跳转会整页刷新，query 存在 URL 里不会丢失）
const initialTypeId = () => {
  const raw = route.query.typeId
  const parsed = Number(raw)
  return raw !== undefined && raw !== '' && Number.isInteger(parsed) && parsed > 0 ? parsed : null
}

const query = reactive({
  page: 1,
  size: 10,
  bikeNo: '',
  typeId: initialTypeId(),
  status: null,
  brand: ''
})

const tableData = ref([])
const total = ref(0)
const loading = ref(false)
const typeOptions = ref([])

/* ---------- ③ 列表加载 ---------- */
const loadData = async () => {
  loading.value = true
  try {
    const { data } = await pageBikes({
      page: query.page,
      size: query.size,
      // 空串 / null 不传，交给后端忽略该条件
      bikeNo: query.bikeNo || undefined,
      typeId: query.typeId ?? undefined,
      status: query.status ?? undefined,
      brand: query.brand || undefined
    })
    tableData.value = data.list || []
    total.value = data.total || 0
  } catch (error) {
    tableData.value = []
    total.value = 0
    ElMessage.error(errorMessage(error, '车辆列表加载失败'))
  } finally {
    loading.value = false
  }
}

/* 类型下拉数据源 */
const loadTypes = async () => {
  try {
    const { data } = await listBikeTypes()
    typeOptions.value = data || []
  } catch (error) {
    ElMessage.error(errorMessage(error, '车辆类型加载失败'))
  }
}

/* 查询：回到第 1 页再请求 */
const handleSearch = () => {
  query.page = 1
  loadData()
}

/* 重置：清空四个条件并回到第 1 页 */
const handleReset = () => {
  query.bikeNo = ''
  query.typeId = null
  query.status = null
  query.brand = ''
  query.page = 1
  loadData()
}

/* 页码或每页条数变化：统一入口，避免 current-change/size-change 双双触发导致重复请求 */
const handlePageChange = (page) => {
  query.page = page
  loadData()
}

/* ---------- ④ 新增 / 编辑弹窗 ---------- */
const formRef = ref(null)
const submitting = ref(false)

const dialog = reactive({
  visible: false,
  isEdit: false,
  id: null
})

// 表单初始值（同时作为重置模板）
const createEmptyForm = () => ({
  bikeNo: '',
  typeId: null,
  brand: '',
  status: 0,
  location: '',
  purchaseDate: '',
  remark: ''
})

const form = reactive(createEmptyForm())

const rules = {
  bikeNo: [
    { required: true, message: '请输入车辆编号', trigger: 'blur' },
    { max: 50, message: '车辆编号不能超过 50 个字符', trigger: 'blur' }
  ],
  typeId: [{ required: true, message: '请选择车辆类型', trigger: 'change' }]
}

/* 车辆入库：重置表单为初始值后打开 */
const openCreate = () => {
  resetForm()
  dialog.isEdit = false
  dialog.id = null
  dialog.visible = true
}

/* 编辑：用当前行数据回填表单（状态不在表单内修改，走状态流转） */
const openEdit = (row) => {
  resetForm()
  dialog.isEdit = true
  dialog.id = row.id
  Object.assign(form, {
    bikeNo: row.bikeNo ?? '',
    typeId: row.typeId ?? null,
    brand: row.brand ?? '',
    status: row.status ?? 0,
    location: row.location ?? '',
    purchaseDate: row.purchaseDate ?? '',
    remark: row.remark ?? ''
  })
  dialog.visible = true
}

/* 弹窗关闭后清空校验状态与表单值 */
const resetForm = () => {
  formRef.value?.clearValidate()
  Object.assign(form, createEmptyForm())
}

/* 提交：按 isEdit 分派到新增 / 编辑接口 */
const handleSubmit = async () => {
  try {
    await formRef.value.validate()
  } catch {
    return // 表单校验未通过，错误提示由 el-form 展示
  }

  submitting.value = true
  try {
    // 空串统一转为 null：日期字段传 "" 会导致后端 LocalDate 反序列化失败，
    // 其它可空字段也一并归一，保证数据库存的是 NULL 而不是空字符串
    const payload = normalize(form)

    if (dialog.isEdit) {
      // 编辑不改状态：状态变更统一走状态流转接口
      const { bikeNo, typeId, brand, location, purchaseDate, remark } = payload
      await updateBike(dialog.id, { bikeNo, typeId, brand, location, purchaseDate, remark })
      ElMessage.success('车辆信息已更新')
    } else {
      await addBike(payload)
      ElMessage.success('车辆入库成功')
    }
    dialog.visible = false
    loadData()
  } catch (error) {
    ElMessage.error(errorMessage(error, dialog.isEdit ? '保存失败' : '入库失败'))
  } finally {
    submitting.value = false
  }
}

/* 把表单里的空串字段归一为 null（数字与布尔值原样保留） */
const normalize = (source) => {
  const result = {}
  Object.entries(source).forEach(([key, value]) => {
    result[key] = typeof value === 'string' && value.trim() === '' ? null : value
  })
  return result
}

/* ---------- ⑤ 删除 / 状态流转 ---------- */
const handleDelete = (row) => {
  ElMessageBox.confirm(`确定删除车辆「${row.bikeNo}」吗？删除后不可恢复。`, '提示', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning'
  })
    .then(async () => {
      try {
        await deleteBike(row.id)
        ElMessage.success('删除成功')
        // 删掉当前页最后一条时回退一页，避免停留在空白页
        if (tableData.value.length === 1 && query.page > 1) {
          query.page -= 1
        }
        loadData()
      } catch (error) {
        ElMessage.error(errorMessage(error, '删除失败'))
      }
    })
    .catch(() => {}) // 用户取消，无需处理
}

const handleChangeStatus = async (row, targetStatus) => {
  try {
    await changeBikeStatus(row.id, targetStatus)
    ElMessage.success(`已变更为「${statusLabel(targetStatus)}」`)
    loadData()
  } catch (error) {
    ElMessage.error(errorMessage(error, '状态流转失败'))
  }
}

/* ---------- ⑥ 错误信息解析 ---------- */
/* 后端异常统一返回 {code, message}，优先展示该 message；
   无响应（后端未启动）时给出连接提示 */
const errorMessage = (error, fallback) => {
  if (error.response) {
    return error.response.data?.message || fallback
  }
  return '无法连接服务器，请检查后端是否启动'
}

/* ---------- 初始化 ---------- */
onMounted(() => {
  loadTypes()
  loadData()
})
</script>

<style scoped>
/* ============ 样式区说明（自上而下对应模板结构） ============
   ① 搜索栏  ② 表格卡片  ③ 分页
   ================================================== */
.bike-list {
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

/* ---------- ② 表格卡片 ---------- */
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

/* 操作列按钮之间留出间距，避免“编辑/状态流转/删除”挤在一起 */
.table-card :deep(.el-table .cell .el-button + .el-dropdown) {
  margin-left: 8px;
}

.table-card :deep(.el-table .cell .el-dropdown + .el-button) {
  margin-left: 8px;
}

/* ---------- ③ 分页 ---------- */
.pagination-box {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}
</style>
