<template>
  <!-- ===================================================================
       维修保养 (BikeRepair.vue) —— 车辆管理 / 维修保养
       自上而下四块内容：
       ① 搜索栏 search-bar   单号 / 车辆编号 / 故障类型 / 状态 四条件组合
       ② 统计条 stat-bar     维修中 / 已完成 / 判定报废 三个计数
       ③ 维修单表格 repair-table 单号、车辆、故障、送修/完成日期、费用、维修人、状态、操作
       ④ 弹窗区
          · 新建/编辑维修单 form-dialog
          · 标记完成 finish-dialog（费用 + 完成日期）
          · 判定报废 scrap-dialog（原因）
          · 维修履历 history-dialog（某辆车的全部维修记录）
       =================================================================== -->
  <div class="bike-repair">
    <!-- ============ ① 搜索栏 ============ -->
    <el-card shadow="never" class="search-card">
      <el-form :model="query" inline class="search-form" @submit.prevent="handleSearch">
        <el-form-item label="维修单号">
          <el-input
            v-model="query.repairNo"
            placeholder="支持模糊查询"
            clearable
            style="width: 170px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>

        <el-form-item label="车辆编号">
          <el-input
            v-model="query.bikeNo"
            placeholder="支持模糊查询"
            clearable
            style="width: 150px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>

        <el-form-item label="故障类型">
          <el-select v-model="query.faultType" placeholder="全部类型" clearable style="width: 150px">
            <el-option v-for="item in faultTypes" :key="item" :label="item" :value="item" />
          </el-select>
        </el-form-item>

        <el-form-item label="维修状态">
          <el-select v-model="query.status" placeholder="全部状态" clearable style="width: 140px">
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
        v-for="item in statusStats"
        :key="item.value"
        class="stat-item"
        :class="{ 'stat-item--active': query.status === item.value }"
        @click="filterByStatus(item.value)"
      >
        <span class="stat-dot" :style="{ background: item.color }" />
        <span class="stat-label">{{ item.label }}</span>
        <span class="stat-value">{{ item.count }}</span>
      </div>
    </div>

    <!-- ============ ③ 维修单表格 ============ -->
    <el-card shadow="never" class="table-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">维修单列表</span>
          <el-button type="primary" :icon="Plus" @click="openCreate">新建维修单</el-button>
        </div>
      </template>

      <el-table
        v-loading="loading"
        :data="tableData"
        border
        stripe
        empty-text="暂无维修记录"
        style="width: 100%"
      >
        <el-table-column prop="repairNo" label="维修单号" width="150" fixed />

        <el-table-column label="送修车辆" width="150">
          <template #default="{ row }">
            <div class="bike-cell">
              <el-button link type="primary" @click="openHistory(row)">{{ row.bikeNo || '—' }}</el-button>
              <span class="bike-sub">{{ row.typeName || '—' }} · {{ row.brand || '—' }}</span>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="故障类型" width="110">
          <template #default="{ row }">
            <el-tag type="info" effect="plain">{{ row.faultType || '—' }}</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="故障描述" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.description || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="送修日期" width="115" align="center">
          <template #default="{ row }">
            <span>{{ row.reportDate || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="完成日期" width="115" align="center">
          <template #default="{ row }">
            <span>{{ row.finishDate || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="费用(元)" width="100" align="right">
          <template #default="{ row }">
            <span :class="{ 'cost-empty': row.cost === null || row.cost === undefined }">
              {{ formatCost(row.cost) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column label="维修人" width="100">
          <template #default="{ row }">
            <span>{{ row.repairman || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="105" align="center">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" effect="light">
              {{ row.statusName || statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <!-- 只有「维修中」的单据才可编辑/结单/报废/取消 -->
            <template v-if="row.status === 0">
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
              <el-button link type="success" @click="openFinish(row)">完成</el-button>
              <el-button link type="danger" @click="openScrap(row)">报废</el-button>
              <el-button link type="info" @click="handleCancel(row)">取消</el-button>
            </template>
            <!-- 终态单据（已完成/判定报废）只留档，可查看履历 -->
            <template v-else>
              <el-button link type="primary" @click="openHistory(row)">维修履历</el-button>
              <span class="archived-hint">已归档</span>
            </template>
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

    <!-- ============ ④-1 新建 / 编辑维修单 ============ -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.isEdit ? '编辑维修单' : '新建维修单'"
      width="580px"
      :close-on-click-modal="false"
      @closed="resetForm"
    >
      <!-- 新建时提示车辆状态会被自动流转，避免用户误以为只加一条记录 -->
      <el-alert
        v-if="!dialog.isEdit"
        type="info"
        :closable="false"
        show-icon
        class="dialog-alert"
        title="保存后该车辆状态将自动变更为「维修中」"
      />

      <el-form ref="formRef" :model="form" :rules="rules" label-width="92px">
        <el-form-item label="送修车辆" prop="bikeId">
          <!-- 编辑时车辆不可更换：换车会让维修履历与费用归错车 -->
          <el-select
            v-model="form.bikeId"
            placeholder="请选择要送修的车辆"
            filterable
            :disabled="dialog.isEdit"
            style="width: 100%"
          >
            <el-option
              v-for="bike in bikeOptions"
              :key="bike.id"
              :label="bikeLabel(bike)"
              :value="bike.id"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="故障类型" prop="faultType">
          <el-select
            v-model="form.faultType"
            placeholder="请选择故障类型"
            filterable
            allow-create
            default-first-option
            style="width: 100%"
          >
            <el-option v-for="item in faultTypes" :key="item" :label="item" :value="item" />
          </el-select>
        </el-form-item>

        <el-form-item label="故障描述" prop="description">
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="如：后轮胎漏气，需更换内胎"
          />
        </el-form-item>

        <el-form-item label="送修日期" prop="reportDate">
          <el-date-picker
            v-model="form.reportDate"
            type="date"
            placeholder="选择日期"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>

        <el-form-item label="维修人" prop="repairman">
          <el-input v-model="form.repairman" placeholder="如 王师傅" maxlength="50" />
        </el-form-item>

        <el-form-item label="备注" prop="remark">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="2"
            maxlength="255"
            show-word-limit
            placeholder="如：待配件到货"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>

    <!-- ============ ④-2 标记完成 ============ -->
    <el-dialog
      v-model="finishDialog.visible"
      title="标记维修完成"
      width="480px"
      :close-on-click-modal="false"
    >
      <el-alert
        type="success"
        :closable="false"
        show-icon
        class="dialog-alert"
        :title="`完成后车辆「${finishDialog.bikeNo}」将恢复为「空闲可租」`"
      />
      <el-form ref="finishFormRef" :model="finishForm" :rules="finishRules" label-width="92px">
        <el-form-item label="维修费用" prop="cost">
          <el-input-number
            v-model="finishForm.cost"
            :min="0"
            :precision="2"
            :step="10"
            controls-position="right"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="完成日期" prop="finishDate">
          <el-date-picker
            v-model="finishForm.finishDate"
            type="date"
            placeholder="默认今天"
            value-format="YYYY-MM-DD"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="维修人" prop="repairman">
          <el-input v-model="finishForm.repairman" maxlength="50" />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="finishForm.remark" type="textarea" :rows="2" maxlength="255" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="finishDialog.visible = false">取消</el-button>
        <el-button type="success" :loading="finishDialog.submitting" @click="handleFinish">
          确认完成
        </el-button>
      </template>
    </el-dialog>

    <!-- ============ ④-3 判定报废 ============ -->
    <el-dialog
      v-model="scrapDialog.visible"
      title="判定报废"
      width="500px"
      :close-on-click-modal="false"
    >
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        class="dialog-alert"
        :title="`报废后车辆「${scrapDialog.bikeNo}」将转为「已报废」终态，不可恢复`"
      />
      <el-form ref="scrapFormRef" :model="scrapForm" :rules="scrapRules" label-width="92px">
        <el-form-item label="报废原因" prop="remark">
          <el-input
            v-model="scrapForm.remark"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="如：车架断裂，无法修复"
          />
        </el-form-item>
        <el-form-item label="费用" prop="cost">
          <el-input-number
            v-model="scrapForm.cost"
            :min="0"
            :precision="2"
            :step="10"
            controls-position="right"
            style="width: 100%"
          />
          <div class="form-hint">可填评估/拆解费用，无则留 0</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="scrapDialog.visible = false">取消</el-button>
        <el-button type="danger" :loading="scrapDialog.submitting" @click="handleScrap">
          确认报废
        </el-button>
      </template>
    </el-dialog>

    <!-- ============ ④-4 维修履历 ============ -->
    <el-dialog
      v-model="historyDialog.visible"
      :title="`维修履历 — ${historyDialog.bikeNo || ''}`"
      width="720px"
    >
      <el-table
        v-loading="historyDialog.loading"
        :data="historyDialog.list"
        border
        size="small"
        empty-text="该车辆暂无维修记录"
        style="width: 100%"
      >
        <el-table-column prop="repairNo" label="维修单号" width="150" />
        <el-table-column prop="faultType" label="故障类型" width="110" />
        <el-table-column prop="reportDate" label="送修日期" width="110" align="center" />
        <el-table-column prop="finishDate" label="完成日期" width="110" align="center" />
        <el-table-column label="费用(元)" width="95" align="right">
          <template #default="{ row }">{{ formatCost(row.cost) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100" align="center">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" effect="light" size="small">
              {{ row.statusName || statusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="repairman" label="维修人" width="90" />
        <el-table-column label="描述" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">{{ row.description || '—' }}</template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 常量：状态字典（与后端 / RepairService 一致）
   ② 查询条件与列表加载
   ③ 统计条：三个状态的计数（来自后端 status-options + 分页 total 的补充查询）
   ④ 新建/编辑
   ⑤ 完成 / 报废 / 取消
   ⑥ 维修履历
   ⑦ errorMessage：统一解析后端 {code, message}
   ================================================== */
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Plus } from '@element-plus/icons-vue'
import {
  pageRepairs,
  addRepair,
  updateRepair,
  finishRepair,
  scrapRepair,
  deleteRepair,
  listRepairsByBike,
  listRepairableBikes,
  listFaultTypes
} from '../../api/repair.js'

/* ---------- ① 状态字典 ---------- */
// 与 repair.sql / RepairService 保持一致：
// 0=维修中(进行中) 1=已完成 2=判定报废
// 注意：这里的「维修中」是维修单状态，不等于车辆状态
const STATUS_OPTIONS = [
  { value: 0, label: '维修中', color: '#e6a23c' },
  { value: 1, label: '已完成', color: '#67c23a' },
  { value: 2, label: '判定报废', color: '#f56c6c' }
]

const statusLabel = (status) =>
  STATUS_OPTIONS.find((item) => item.value === status)?.label || '未知'

const statusTagType = (status) => {
  switch (status) {
    case 0:
      return 'warning'
    case 1:
      return 'success'
    case 2:
      return 'danger'
    default:
      return 'info'
  }
}

/* 费用展示：未填写显示「—」，已填写保留两位小数 */
const formatCost = (cost) => {
  if (cost === null || cost === undefined || cost === '') return '—'
  return Number(cost).toFixed(2)
}

/* ---------- ② 查询条件与列表 ---------- */
const query = reactive({
  page: 1,
  size: 10,
  repairNo: '',
  bikeNo: '',
  faultType: null,
  status: null
})

const tableData = ref([])
const total = ref(0)
const loading = ref(false)

// 下拉与统计用的字典数据
const faultTypes = ref([])
const bikeOptions = ref([])

const loadData = async () => {
  loading.value = true
  try {
    const { data } = await pageRepairs({
      page: query.page,
      size: query.size,
      repairNo: query.repairNo || undefined,
      bikeNo: query.bikeNo || undefined,
      faultType: query.faultType || undefined,
      status: query.status ?? undefined
    })
    tableData.value = data.list || []
    total.value = data.total || 0
  } catch (error) {
    tableData.value = []
    total.value = 0
    ElMessage.error(errorMessage(error, '维修记录加载失败'))
  } finally {
    loading.value = false
  }
}

/* 车辆下拉与故障类型字典（新建弹窗用） */
const loadOptions = async () => {
  try {
    const [bikeRes, faultRes] = await Promise.all([listRepairableBikes(), listFaultTypes()])
    bikeOptions.value = bikeRes.data || []
    faultTypes.value = faultRes.data || []
  } catch (error) {
    ElMessage.error(errorMessage(error, '下拉数据加载失败'))
  }
}

const bikeLabel = (bike) =>
  `${bike.bikeNo}｜${bike.typeName || '未知类型'}｜${bike.brand || '无品牌'}`

const handleSearch = () => {
  query.page = 1
  loadData()
}

const handleReset = () => {
  query.repairNo = ''
  query.bikeNo = ''
  query.faultType = null
  query.status = null
  query.page = 1
  loadData()
}

const handlePageChange = (page) => {
  query.page = page
  loadData()
}

/* ---------- ③ 统计条 ---------- */
/* 三个状态的计数：通过「按状态过滤只取 1 条」拿到 total，
   避免为一个计数新增后端接口（3 次轻量请求，数据量小、代价可接受） */
const statusCounts = ref({ 0: 0, 1: 0, 2: 0 })

const loadCounts = async () => {
  try {
    const results = await Promise.all(
      STATUS_OPTIONS.map((item) =>
        pageRepairs({ page: 1, size: 1, status: item.value, bikeNo: query.bikeNo || undefined })
      )
    )
    const counts = {}
    results.forEach((res, index) => {
      counts[STATUS_OPTIONS[index].value] = res.data?.total || 0
    })
    statusCounts.value = counts
  } catch {
    // 统计条失败不打断主流程，静默处理（列表本身会给出错误提示）
  }
}

const statusStats = computed(() =>
  STATUS_OPTIONS.map((item) => ({
    ...item,
    count: statusCounts.value[item.value] ?? 0
  }))
)

/* 点统计项 = 按该状态过滤；再点一次取消过滤 */
const filterByStatus = (status) => {
  query.status = query.status === status ? null : status
  query.page = 1
  loadData()
}

/* 刷新列表时同步刷新统计 */
const refreshAll = () => {
  loadData()
  loadCounts()
}

/* ---------- ④ 新建 / 编辑 ---------- */
const formRef = ref(null)
const submitting = ref(false)

const dialog = reactive({
  visible: false,
  isEdit: false,
  id: null
})

const createEmptyForm = () => ({
  bikeId: null,
  faultType: '',
  description: '',
  reportDate: new Date().toISOString().slice(0, 10), // 默认今天
  repairman: '',
  remark: ''
})

const form = reactive(createEmptyForm())

const rules = {
  bikeId: [{ required: true, message: '请选择送修车辆', trigger: 'change' }],
  faultType: [{ required: true, message: '请选择或输入故障类型', trigger: 'change' }],
  reportDate: [{ required: true, message: '请选择送修日期', trigger: 'change' }]
}

const openCreate = async () => {
  resetForm()
  dialog.isEdit = false
  dialog.id = null
  // 每次打开都重新拉取可选车辆，保证「空闲可租」列表是最新的
  await loadOptions()
  dialog.visible = true
}

const openEdit = async (row) => {
  resetForm()
  dialog.isEdit = true
  dialog.id = row.id
  await loadOptions()
  // 编辑时当前车辆可能已不在「可送修」列表（状态已变），
  // 手动补一条选项，否则下拉会显示为空 id
  if (row.bikeId && !bikeOptions.value.some((b) => b.id === row.bikeId)) {
    bikeOptions.value = [
      { id: row.bikeId, bikeNo: row.bikeNo, typeName: row.typeName, brand: row.brand },
      ...bikeOptions.value
    ]
  }
  Object.assign(form, {
    bikeId: row.bikeId ?? null,
    faultType: row.faultType ?? '',
    description: row.description ?? '',
    reportDate: row.reportDate ?? '',
    repairman: row.repairman ?? '',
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
    const payload = normalize(form)
    if (dialog.isEdit) {
      // 编辑不允许改车辆，只提交维修单自身字段
      const { faultType, description, reportDate, repairman, remark } = payload
      await updateRepair(dialog.id, { faultType, description, reportDate, repairman, remark })
      ElMessage.success('维修单已更新')
    } else {
      await addRepair(payload)
      ElMessage.success('维修单已创建，车辆已转为「维修中」')
    }
    dialog.visible = false
    refreshAll()
  } catch (error) {
    ElMessage.error(errorMessage(error, dialog.isEdit ? '保存失败' : '创建失败'))
  } finally {
    submitting.value = false
  }
}

/* 空串归一为 null：日期字段传 "" 会导致后端 LocalDate 反序列化失败 */
const normalize = (source) => {
  const result = {}
  Object.entries(source).forEach(([key, value]) => {
    result[key] = typeof value === 'string' && value.trim() === '' ? null : value
  })
  return result
}

/* ---------- ⑤ 完成 / 报废 / 取消 ---------- */
const finishFormRef = ref(null)
const finishDialog = reactive({ visible: false, submitting: false, id: null, bikeNo: '' })
const finishForm = reactive({ cost: 0, finishDate: '', repairman: '', remark: '' })
const finishRules = {
  cost: [{ required: true, message: '请填写维修费用（免费填 0）', trigger: 'blur' }]
}

const openFinish = (row) => {
  finishFormRef.value?.clearValidate()
  finishDialog.id = row.id
  finishDialog.bikeNo = row.bikeNo
  Object.assign(finishForm, {
    cost: row.cost ?? 0,
    finishDate: new Date().toISOString().slice(0, 10),
    repairman: row.repairman ?? '',
    remark: row.remark ?? ''
  })
  finishDialog.visible = true
}

const handleFinish = async () => {
  try {
    await finishFormRef.value.validate()
  } catch {
    return
  }
  finishDialog.submitting = true
  try {
    await finishRepair(finishDialog.id, normalize(finishForm))
    ElMessage.success('维修已完成，车辆已恢复为「空闲可租」')
    finishDialog.visible = false
    refreshAll()
  } catch (error) {
    ElMessage.error(errorMessage(error, '操作失败'))
  } finally {
    finishDialog.submitting = false
  }
}

const scrapFormRef = ref(null)
const scrapDialog = reactive({ visible: false, submitting: false, id: null, bikeNo: '' })
const scrapForm = reactive({ remark: '', cost: 0 })
const scrapRules = {
  remark: [{ required: true, message: '请填写报废原因', trigger: 'blur' }]
}

const openScrap = (row) => {
  scrapFormRef.value?.clearValidate()
  scrapDialog.id = row.id
  scrapDialog.bikeNo = row.bikeNo
  Object.assign(scrapForm, { remark: '', cost: 0 })
  scrapDialog.visible = true
}

const handleScrap = async () => {
  try {
    await scrapFormRef.value.validate()
  } catch {
    return
  }
  scrapDialog.submitting = true
  try {
    await scrapRepair(scrapDialog.id, normalize(scrapForm))
    ElMessage.success('已判定报废，车辆已转为「已报废」')
    scrapDialog.visible = false
    refreshAll()
  } catch (error) {
    ElMessage.error(errorMessage(error, '操作失败'))
  } finally {
    scrapDialog.submitting = false
  }
}

/* 取消维修：删除维修单，车辆恢复空闲可租 */
const handleCancel = (row) => {
  ElMessageBox.confirm(
    `确定取消「${row.repairNo}」这次维修吗？` +
      `\n车辆「${row.bikeNo}」将恢复为「空闲可租」，该维修单会被删除。`,
    '取消维修',
    { confirmButtonText: '确认取消维修', cancelButtonText: '再想想', type: 'warning' }
  )
    .then(async () => {
      try {
        await deleteRepair(row.id)
        ElMessage.success('已取消维修，车辆恢复为「空闲可租」')
        if (tableData.value.length === 1 && query.page > 1) {
          query.page -= 1
        }
        refreshAll()
      } catch (error) {
        ElMessage.error(errorMessage(error, '取消失败'))
      }
    })
    .catch(() => {})
}

/* ---------- ⑥ 维修履历 ---------- */
const historyDialog = reactive({
  visible: false,
  loading: false,
  bikeNo: '',
  bikeId: null,
  list: []
})

const openHistory = async (row) => {
  historyDialog.bikeId = row.bikeId
  historyDialog.bikeNo = row.bikeNo
  historyDialog.list = []
  historyDialog.visible = true
  historyDialog.loading = true
  try {
    const { data } = await listRepairsByBike(row.bikeId)
    historyDialog.list = data || []
  } catch (error) {
    ElMessage.error(errorMessage(error, '维修履历加载失败'))
  } finally {
    historyDialog.loading = false
  }
}

/* ---------- ⑦ 错误信息解析 ---------- */
const errorMessage = (error, fallback) => {
  if (error.response) {
    return error.response.data?.message || fallback
  }
  return '无法连接服务器，请检查后端是否启动'
}

/* ---------- 初始化 ---------- */
onMounted(() => {
  loadOptions()
  refreshAll()
})
</script>

<style scoped>
.bike-repair {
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
  flex: 0 0 auto;
}

.stat-item:hover {
  border-color: #c6e2ff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.06);
}

/* 当前正按该状态过滤时高亮，给用户明确的筛选反馈 */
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

/* 送修车辆单元格：编号在上、类型品牌在下，省一列宽度 */
.bike-cell {
  display: flex;
  flex-direction: column;
  line-height: 1.4;
}

.bike-sub {
  font-size: 12px;
  color: #909399;
}

.cost-empty {
  color: #c0c4cc;
}

.archived-hint {
  color: #c0c4cc;
  font-size: 12px;
  margin-left: 4px;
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

.form-hint {
  font-size: 12px;
  color: #909399;
  line-height: 1.5;
}

.table-card :deep(.el-table .cell .el-button + .el-button) {
  margin-left: 8px;
}
</style>
