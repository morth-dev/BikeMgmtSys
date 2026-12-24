<template>
  <!-- ===================================================================
       租借记录 (RentList.vue) —— /home/rent/list
       页面结构：
       ① 费率提示条 rate-bar   展示当前生效费率（来自系统设置，随时可变）
       ② 统计条 stat-bar       在借/逾期/已归还/营业收入，可点击筛选
       ③ 搜索栏 search-card    单号/会员姓名/车辆编号/状态/仅看逾期
       ④ 记录表 table-card     租借记录列表 + 行操作
       ⑤ 租借弹窗 rent-dialog  选会员 + 选车 + 租借时长 + 实时费用预估
       =================================================================== -->
  <div class="rent-list">
    <!-- ============ ① 费率提示条 ============ -->
    <!-- 费率由「系统设置」驱动，页面上明示，避免前台按记忆中的旧价报给会员 -->
    <el-alert type="info" :closable="false" class="rate-bar">
      <template #default>
        <span class="rate-title">当前计费规则</span>
        <el-tag effect="plain" class="rate-tag">
          租金 {{ stats.pricePerHour }} 元/小时（不足 1 小时按 1 小时计）
        </el-tag>
        <el-tag effect="plain" type="success" class="rate-tag">
          押金 {{ stats.depositStandard }} 元（归还时全额退还）
        </el-tag>
        <el-tag effect="plain" type="warning" class="rate-tag">
          逾期 {{ stats.overdueRate }} 元/小时
        </el-tag>
        <el-tag effect="plain" class="rate-tag">
          逾期 {{ stats.overdueGraceMinutes }} 分钟内不收费
        </el-tag>
        <el-tag effect="plain" type="danger" class="rate-tag">
          单次最长 {{ stats.maxRentHours }} 小时
        </el-tag>
      </template>
    </el-alert>

    <!-- ============ ② 统计条 ============ -->
    <el-row :gutter="12" class="stat-bar">
      <el-col v-for="item in statCards" :key="item.key" :xs="12" :sm="8" :md="4">
        <div
          class="stat-card"
          :class="{ 'stat-card--active': activeStatKey === item.key }"
          @click="toggleStat(item)"
        >
          <div class="stat-value" :style="{ color: item.color }">{{ item.value }}</div>
          <div class="stat-label">{{ item.label }}</div>
        </div>
      </el-col>
    </el-row>

    <!-- ============ ③ 搜索栏 ============ -->
    <el-card shadow="never" class="search-card">
      <el-form :inline="true" @submit.prevent>
        <el-form-item label="租借单号">
          <el-input v-model="query.rentNo" placeholder="模糊匹配" clearable style="width: 165px" />
        </el-form-item>
        <el-form-item label="会员姓名">
          <el-input v-model="query.memberName" placeholder="模糊匹配" clearable style="width: 140px" />
        </el-form-item>
        <el-form-item label="车辆编号">
          <el-input v-model="query.bikeNo" placeholder="模糊匹配" clearable style="width: 150px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 120px">
            <el-option
              v-for="opt in statusOptions"
              :key="opt.status"
              :label="opt.statusName"
              :value="opt.status"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="仅看逾期">
          <el-switch v-model="query.overdueOnly" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" @click="handleSearch">查询</el-button>
          <el-button :icon="Refresh" @click="handleReset">重置</el-button>
          <el-button type="success" :icon="Plus" @click="openRentDialog">办理租借</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- ============ ④ 记录表 ============ -->
    <el-card shadow="never" class="table-card">
      <el-table v-loading="loading" :data="rows" stripe style="width: 100%">
        <el-table-column prop="rentNo" label="租借单号" width="140" />

        <el-table-column label="会员" min-width="150">
          <template #default="{ row }">
            <div class="cell-main">{{ row.memberName || '—' }}</div>
            <div class="cell-sub">
              {{ row.memberPhone || '' }}
              <el-tag v-if="row.memberLevelName" size="small" effect="plain">
                {{ row.memberLevelName }}
              </el-tag>
            </div>
          </template>
        </el-table-column>

        <el-table-column label="车辆" min-width="140">
          <template #default="{ row }">
            <div class="cell-main">{{ row.bikeNo || '—' }}</div>
            <div class="cell-sub">{{ row.typeName || '' }} {{ row.brand || '' }}</div>
          </template>
        </el-table-column>

        <el-table-column label="租借 / 应还" min-width="200">
          <template #default="{ row }">
            <div class="cell-sub">{{ formatTime(row.rentTime) }}</div>
            <div class="cell-main" :class="{ 'text-danger': isOverdue(row) }">
              → {{ formatTime(row.dueTime) }}
            </div>
          </template>
        </el-table-column>

        <el-table-column label="状态" width="110" align="center">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" effect="light">
              {{ row.statusName }}
            </el-tag>
            <!-- 逾期是「租借中」的附加属性，单独打标才看得见 -->
            <div v-if="isOverdue(row)" class="overdue-tip">已逾期</div>
          </template>
        </el-table-column>

        <el-table-column label="费用" min-width="170">
          <template #default="{ row }">
            <template v-if="row.status === 2">
              <span class="cell-sub">已取消，无费用</span>
            </template>
            <template v-else>
              <div class="cell-main">租金 {{ money(row.rentFee) }}</div>
              <div v-if="row.overdueFee > 0" class="cell-sub text-danger">
                逾期费 {{ money(row.overdueFee) }}
                <el-tooltip v-if="isWaived(row)" :content="`原始 ${money(row.originalOverdueFee)}：${row.waiveReason}`">
                  <el-tag size="small" type="warning" effect="plain">已减免</el-tag>
                </el-tooltip>
              </div>
              <div v-if="row.status === 0 && row.preview" class="cell-sub text-muted">
                预估 {{ money(row.preview.rentFee + row.preview.overdueFee) }}
              </div>
            </template>
          </template>
        </el-table-column>

        <el-table-column label="押金" min-width="140">
          <template #default="{ row }">
            <div class="cell-sub">收 {{ money(row.deposit) }}</div>
            <div v-if="row.refundDeposit !== null && row.status !== 2" class="cell-sub">
              退 {{ money(row.refundDeposit) }}
            </div>
            <div v-if="row.status === 2" class="cell-sub">已全额退还</div>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="190" fixed="right">
          <template #default="{ row }">
            <el-button link type="info" @click="openDetail(row)">详情</el-button>
            <!-- 只有租借中的记录可归还 / 续租 / 取消 -->
            <template v-if="row.status === 0">
              <el-button link type="primary" @click="openReturn(row)">归还</el-button>
              <el-button link type="warning" @click="openExtend(row)">续租</el-button>
              <el-button link type="danger" @click="handleCancel(row)">取消</el-button>
            </template>
          </template>
        </el-table-column>

        <template #empty>
          <el-empty description="暂无租借记录" />
        </template>
      </el-table>

      <el-pagination
        v-model:current-page="query.page"
        v-model:page-size="query.size"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next, jumper"
        class="pager"
        @size-change="loadData"
        @current-change="loadData"
      />
    </el-card>

    <!-- ============ ⑤ 办理租借弹窗 ============ -->
    <el-dialog
      v-model="rentDialog.visible"
      title="办理租借"
      width="620px"
      :close-on-click-modal="false"
      @closed="resetRentForm"
    >
      <el-form ref="rentFormRef" :model="rentForm" :rules="rentRules" label-width="100px">
        <el-form-item label="租借会员" prop="memberId">
          <el-select
            v-model="rentForm.memberId"
            filterable
            placeholder="搜索会员姓名或手机号"
            style="width: 100%"
          >
            <el-option
              v-for="m in members"
              :key="m.id"
              :label="`${m.name}（${m.phone}）${m.levelName}`"
              :value="m.id"
            />
          </el-select>
          <!-- 会员被停用则不可租借，提前提示比提交后报错友好 -->
          <div v-if="selectedMember" class="form-tip">
            当前押金余额 {{ money(selectedMember.deposit) }} 元，
            累计消费 {{ money(selectedMember.totalSpent) }} 元
          </div>
        </el-form-item>

        <el-form-item label="租借车辆" prop="bikeId">
          <el-select
            v-model="rentForm.bikeId"
            filterable
            placeholder="仅显示空闲可租车辆"
            style="width: 100%"
          >
            <el-option
              v-for="b in availableBikes"
              :key="b.id"
              :label="`${b.bikeNo}｜${b.typeName || ''} ${b.brand || ''}`"
              :value="b.id"
            />
          </el-select>
          <div class="form-tip">列表仅含「空闲可租」车辆</div>
        </el-form-item>

        <el-form-item label="租借时长" prop="rentHours">
          <el-input-number
            v-model="rentForm.rentHours"
            :min="1"
            :max="stats.maxRentHours"
            controls-position="right"
          />
          <span class="form-tip">小时（上限 {{ stats.maxRentHours }} 小时，不足 1 小时按 1 小时计）</span>
        </el-form-item>

        <!-- 实时费用预估：前台在确认前就能告知会员需付多少 -->
        <el-form-item label="费用预估">
          <div class="estimate-box">
            <div class="estimate-row">
              <span>应还时间</span>
              <strong>{{ estimatedDueTime }}</strong>
            </div>
            <div class="estimate-row">
              <span>租金（{{ rentForm.rentHours }} 小时 × {{ stats.pricePerHour }} 元）</span>
              <strong>{{ money(estimatedRentFee) }} 元</strong>
            </div>
            <div class="estimate-row">
              <span>需收押金</span>
              <strong>{{ money(stats.depositStandard) }} 元</strong>
            </div>
            <el-divider class="estimate-divider" />
            <div class="estimate-row estimate-row--total">
              <span>合计收取</span>
              <strong class="text-danger">{{ money(estimatedTotal) }} 元</strong>
            </div>
            <div class="estimate-note">
              押金在归还时全额退还（逾期费将从退款中抵扣）
            </div>
          </div>
        </el-form-item>

        <el-form-item label="备注">
          <el-input v-model="rentForm.remark" maxlength="255" placeholder="可留空" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="rentDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleRent">确认租借</el-button>
      </template>
    </el-dialog>

    <!-- ============ 详情弹窗 ============ -->
    <el-dialog v-model="detailDialog.visible" title="租借详情" width="640px">
      <el-descriptions v-if="detailDialog.row" :column="2" border>
        <el-descriptions-item label="租借单号">{{ detailDialog.row.rentNo }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="statusTagType(detailDialog.row.status)" effect="light">
            {{ detailDialog.row.statusName }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="会员">
          {{ detailDialog.row.memberName }}（{{ detailDialog.row.memberPhone }}）
        </el-descriptions-item>
        <el-descriptions-item label="会员等级">{{ detailDialog.row.memberLevelName || '—' }}</el-descriptions-item>
        <el-descriptions-item label="车辆">
          {{ detailDialog.row.bikeNo }} {{ detailDialog.row.typeName || '' }}
        </el-descriptions-item>
        <el-descriptions-item label="品牌">{{ detailDialog.row.brand || '—' }}</el-descriptions-item>
        <el-descriptions-item label="起租时间">{{ formatTime(detailDialog.row.rentTime) }}</el-descriptions-item>
        <el-descriptions-item label="应还时间">{{ formatTime(detailDialog.row.dueTime) }}</el-descriptions-item>
        <el-descriptions-item label="归还时间">
          {{ detailDialog.row.returnTime ? formatTime(detailDialog.row.returnTime) : '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="计费时长">
          {{ detailDialog.row.rentHours != null ? detailDialog.row.rentHours + ' 小时' : '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="租金">{{ money(detailDialog.row.rentFee) }} 元</el-descriptions-item>
        <el-descriptions-item label="押金">{{ money(detailDialog.row.deposit) }} 元</el-descriptions-item>
        <el-descriptions-item label="逾期费">
          <span :class="{ 'text-danger': detailDialog.row.overdueFee > 0 }">
            {{ money(detailDialog.row.overdueFee) }} 元
          </span>
        </el-descriptions-item>
        <el-descriptions-item label="实退押金">
          {{ money(detailDialog.row.refundDeposit) }} 元
        </el-descriptions-item>
        <el-descriptions-item label="续租次数">{{ detailDialog.row.extendCount }} 次</el-descriptions-item>
        <el-descriptions-item label="备注">{{ detailDialog.row.remark || '—' }}</el-descriptions-item>
        <!-- 减免留痕：原始金额与原因都要能看见，否则减免就是无声的账目变动 -->
        <template v-if="isWaived(detailDialog.row)">
          <el-descriptions-item label="原始逾期费">
            {{ money(detailDialog.row.originalOverdueFee) }} 元
          </el-descriptions-item>
          <el-descriptions-item label="减免原因">
            {{ detailDialog.row.waiveReason || '—' }}
          </el-descriptions-item>
        </template>
      </el-descriptions>
      <template #footer>
        <el-button type="primary" @click="detailDialog.visible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 状态与数据加载
   ② 统计卡片
   ③ 查询与重置
   ④ 办理租借（含费用预估）
   ⑤ 续租 / 取消 / 详情
   ⑥ 工具函数

   设计要点：
   · 费率不在此处硬编码，全部来自 GET /api/rent/stats（其值取自系统设置），
     并在页面顶部明示，避免前台按记忆中的旧价报价。
   · 费用预估用前端算，但**归还结算由后端算**（预览接口）。
     前端算只为即时反馈，最终金额一律以后端为准。
   · 只有「租借中」的记录才显示归还/续租/取消按钮 ——
     已归还与已取消是历史留档，后端也会拒绝这类操作。
   ================================================== */
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Plus } from '@element-plus/icons-vue'
import {
  pageRents,
  getRent,
  previewReturn,
  rentBike,
  returnBike,
  extendRent,
  cancelRent,
  getRentStats,
  listRentStatusOptions
} from '../../api/rent.js'
import { listActiveMembers } from '../../api/member.js'
import { listAvailableBikes } from '../../api/bike.js'

/* ---------- ① 状态与数据加载 ---------- */
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const statusOptions = ref([])
const members = ref([])
const availableBikes = ref([])
const stats = reactive({
  renting: 0,
  overdue: 0,
  returned: 0,
  canceled: 0,
  totalIncome: 0,
  depositHeld: 0,
  pricePerHour: 0,
  depositStandard: 0,
  overdueRate: 0,
  overdueGraceMinutes: 0,
  maxRentHours: 72
})

const query = reactive({
  page: 1,
  size: 10,
  rentNo: '',
  memberName: '',
  bikeNo: '',
  status: null,
  overdueOnly: false
})

/** 当前生效的统计筛选（点击统计卡片会写入这里） */
const activeStatKey = ref('')

const loadData = async () => {
  loading.value = true
  try {
    // 空字符串要丢掉：后端会把 "" 当成有值条件，导致查询不到数据
    const params = { page: query.page, size: query.size }
    if (query.rentNo) params.rentNo = query.rentNo
    if (query.memberName) params.memberName = query.memberName
    if (query.bikeNo) params.bikeNo = query.bikeNo
    if (query.status !== null && query.status !== '') params.status = query.status
    if (query.overdueOnly) params.overdueOnly = true

    const { data } = await pageRents(params)
    rows.value = data.list || []
    total.value = data.total || 0
  } catch (error) {
    rows.value = []
    total.value = 0
    ElMessage.error(errorMessage(error, '租借记录加载失败'))
  } finally {
    loading.value = false
  }
}

const loadStats = async () => {
  try {
    const { data } = await getRentStats()
    Object.assign(stats, data)
  } catch (error) {
    ElMessage.error(errorMessage(error, '费率信息加载失败'))
  }
}

const loadOptions = async () => {
  try {
    const [s, m, b] = await Promise.all([
      listRentStatusOptions(),
      listActiveMembers(),
      listAvailableBikes()
    ])
    statusOptions.value = s.data || []
    members.value = m.data || []
    availableBikes.value = b.data || []
  } catch (error) {
    ElMessage.error(errorMessage(error, '下拉数据加载失败'))
  }
}

/* ---------- ② 统计卡片 ---------- */
const statCards = computed(() => [
  { key: 'renting', label: '在借中', value: stats.renting, color: '#409eff' },
  { key: 'overdue', label: '已逾期', value: stats.overdue, color: '#f56c6c' },
  { key: 'returned', label: '已归还', value: stats.returned, color: '#67c23a' },
  { key: 'canceled', label: '已取消', value: stats.canceled, color: '#909399' },
  { key: 'income', label: '营业收入(元)', value: money(stats.totalIncome), color: '#e6a23c' },
  { key: 'deposit', label: '在借押金(元)', value: money(stats.depositHeld), color: '#909399' }
])

/**
 * 点击统计卡片快速筛选
 * 再次点击同一卡片取消筛选（否则用户没有明显的「取消」入口）
 */
const toggleStat = (item) => {
  if (activeStatKey.value === item.key) {
    activeStatKey.value = ''
    query.status = null
    query.overdueOnly = false
  } else {
    activeStatKey.value = item.key
    query.overdueOnly = false
    if (item.key === 'renting') {
      query.status = 0
    } else if (item.key === 'overdue') {
      query.status = 0
      query.overdueOnly = true
    } else if (item.key === 'returned') {
      query.status = 1
    } else if (item.key === 'canceled') {
      query.status = 2
    } else {
      // 收入 / 押金是金额指标，不映射到状态筛选
      query.status = null
      activeStatKey.value = ''
      return
    }
  }
  query.page = 1
  loadData()
}

/* ---------- ③ 查询与重置 ---------- */
const handleSearch = () => {
  query.page = 1
  loadData()
}

const handleReset = () => {
  query.page = 1
  query.rentNo = ''
  query.memberName = ''
  query.bikeNo = ''
  query.status = null
  query.overdueOnly = false
  activeStatKey.value = ''
  loadData()
}

/* ---------- ④ 办理租借 ---------- */
const rentFormRef = ref(null)
const submitting = ref(false)
const rentDialog = reactive({ visible: false })

const createEmptyRentForm = () => ({
  memberId: null,
  bikeId: null,
  rentHours: 2,
  remark: ''
})

const rentForm = reactive(createEmptyRentForm())

const rentRules = {
  memberId: [{ required: true, message: '请选择租借会员', trigger: 'change' }],
  bikeId: [{ required: true, message: '请选择租借车辆', trigger: 'change' }],
  rentHours: [{ required: true, message: '请输入租借时长', trigger: 'blur' }]
}

const selectedMember = computed(
  () => members.value.find((m) => m.id === rentForm.memberId) || null
)

/**
 * 前端费用预估
 * 注意：这与后端 buildPreview 是两套实现，前端这份仅用于即时反馈，
 * 最终金额以后端结算为准（后端才是唯一计费权威）。
 */
const estimatedRentFee = computed(
  () => toNum(rentForm.rentHours) * toNum(stats.pricePerHour)
)

const estimatedTotal = computed(
  () => estimatedRentFee.value + toNum(stats.depositStandard)
)

const estimatedDueTime = computed(() => {
  if (!rentForm.rentHours) return '—'
  const d = new Date()
  d.setHours(d.getHours() + Number(rentForm.rentHours))
  return formatTime(d.toISOString())
})

const openRentDialog = async () => {
  // 每次打开都刷新会员与可租车辆，避免用到过期列表（如刚被他人租走的车）
  await loadOptions()
  rentForm.memberId = null
  rentForm.bikeId = null
  rentForm.rentHours = 2
  rentForm.remark = ''
  rentDialog.visible = true
}

const resetRentForm = () => {
  rentFormRef.value?.clearValidate()
  Object.assign(rentForm, createEmptyRentForm())
}

const handleRent = async () => {
  try {
    await rentFormRef.value.validate()
  } catch {
    return
  }
  submitting.value = true
  try {
    const { data } = await rentBike({
      memberId: rentForm.memberId,
      bikeId: rentForm.bikeId,
      rentHours: rentForm.rentHours,
      remark: rentForm.remark || null
    })
    ElMessage.success(`租借成功，单号 ${data.rentNo}，已收押金 ${money(data.deposit)} 元`)
    rentDialog.visible = false
    await Promise.all([loadData(), loadStats(), loadOptions()])
  } catch (error) {
    ElMessage.error(errorMessage(error, '租借失败'))
  } finally {
    submitting.value = false
  }
}

/* ---------- ⑤ 续租 / 取消 / 详情 ---------- */
const handleExtend = (row) => {
  ElMessageBox.prompt(
    `当前应还时间：${formatTime(row.dueTime)}\n请输入延长的小时数（总时长不得超过 ${stats.maxRentHours} 小时）：`,
    '续租',
    {
      confirmButtonText: '确认续租',
      cancelButtonText: '取消',
      inputPattern: /^[1-9]\d*$/,
      inputErrorMessage: '请输入大于 0 的整数小时数',
      inputValue: '1'
    }
  )
    .then(async ({ value }) => {
      try {
        const { data } = await extendRent(row.id, Number(value))
        ElMessage.success(`续租成功，新的应还时间：${formatTime(data.dueTime)}`)
        await Promise.all([loadData(), loadStats()])
      } catch (error) {
        ElMessage.error(errorMessage(error, '续租失败'))
      }
    })
    .catch(() => {})
}

const handleCancel = (row) => {
  ElMessageBox.prompt(
    `确定取消租借单「${row.rentNo}」吗？\n` +
      `取消后不产生任何费用，押金 ${money(row.deposit)} 元全额退还，车辆恢复为「空闲可租」。`,
    '取消租借',
    {
      confirmButtonText: '确认取消',
      cancelButtonText: '再想想',
      inputPlaceholder: '请输入取消原因（如：会员临时取消、开单选错车辆）',
      inputValidator: (v) => (v && v.trim() ? true : '请填写取消原因'),
      type: 'warning'
    }
  )
    .then(async ({ value }) => {
      try {
        await cancelRent(row.id, value.trim())
        ElMessage.success('已取消租借，押金已全额退还')
        await Promise.all([loadData(), loadStats(), loadOptions()])
      } catch (error) {
        ElMessage.error(errorMessage(error, '取消失败'))
      }
    })
    .catch(() => {})
}

const detailDialog = reactive({ visible: false, row: null })

const openDetail = async (row) => {
  try {
    const { data } = await getRent(row.id)
    detailDialog.row = data
    detailDialog.visible = true
  } catch (error) {
    ElMessage.error(errorMessage(error, '详情加载失败'))
  }
}

/* ---------- ⑥ 工具函数 ---------- */
const money = (v) => {
  if (v === null || v === undefined || v === '') return '0.00'
  return Number(v).toFixed(2)
}

const toNum = (v) => {
  const n = Number(v)
  return Number.isNaN(n) ? 0 : n
}

const formatTime = (v) => {
  if (!v) return '—'
  const d = new Date(v)
  if (Number.isNaN(d.getTime())) return v
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

/** 记录是否逾期：仅「租借中」且已过应还时间 */
const isOverdue = (row) => row.status === 0 && row.preview && row.preview.overdue

/** 逾期费是否被人工减免过 */
const isWaived = (row) =>
  row.originalOverdueFee !== null &&
  row.overdueFee !== null &&
  toNum(row.originalOverdueFee) > toNum(row.overdueFee)

const statusTagType = (status) => {
  if (status === 0) return 'primary'
  if (status === 1) return 'success'
  return 'info'
}

const errorMessage = (error, fallback) => {
  if (error.response) {
    return error.response.data?.message || fallback
  }
  return '无法连接服务器，请检查后端是否启动'
}

/* ---------- 初始化 ---------- */
onMounted(async () => {
  await loadStats()
  await loadOptions()
  await loadData()
})

/**
 * 快捷归还
 * <p>
 * 先请求后端结算预览（与真正的归还结算同一套算法），把金额明示给前台确认，
 * 避免「先点了归还才发现要补缴」的意外。
 */
const openReturn = (row) => {
  // 直接调用归还流程：先拉预览，再确认
  previewReturn(row.id)
    .then(({ data }) => {
      const lines = [
        `会员：${row.memberName}（${row.memberPhone}）`,
        `车辆：${row.bikeNo}`,
        `已租时长：${data.elapsedHours} 小时`,
        `租金：${money(data.rentFee)} 元`,
        `逾期费：${money(data.overdueFee)} 元${data.withinGrace ? '（宽限期内，不计费）' : ''}`,
        `应退押金：${money(data.refundDeposit)} 元`
      ]
      if (toNum(data.extraPayable) > 0) {
        lines.push(`⚠ 押金不足以抵扣，需另行补缴 ${money(data.extraPayable)} 元`)
      }
      return ElMessageBox.confirm(lines.join('\n'), '确认归还', {
        confirmButtonText: '确认归还',
        cancelButtonText: '取消',
        type: 'info'
      })
    })
    .then(async () => {
      try {
        await returnBike(row.id, {})
        ElMessage.success('归还成功，费用已结算')
        await Promise.all([loadData(), loadStats(), loadOptions()])
      } catch (error) {
        ElMessage.error(errorMessage(error, '归还失败'))
      }
    })
    .catch(() => {})
}</script>

<style scoped>
.rent-list {
  max-width: 1400px;
  margin: 0 auto;
}

/* ---------- ① 费率提示条 ---------- */
.rate-bar {
  margin-bottom: 12px;
}

.rate-title {
  font-weight: 600;
  margin-right: 10px;
  color: #303133;
}

.rate-tag {
  margin-right: 6px;
}

/* ---------- ② 统计条 ---------- */
.stat-bar {
  margin-bottom: 12px;
}

.stat-card {
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 12px 8px;
  text-align: center;
  cursor: pointer;
  transition: all 0.2s;
  margin-bottom: 8px;
}

.stat-card:hover {
  box-shadow: 0 2px 10px rgba(0, 0, 0, 0.08);
}

/* 选中态：让用户明确知道当前列表被哪个条件过滤了 */
.stat-card--active {
  border-color: #409eff;
  background: #ecf5ff;
}

.stat-value {
  font-size: 20px;
  font-weight: 600;
  line-height: 1.3;
}

.stat-label {
  font-size: 12px;
  color: #909399;
  margin-top: 2px;
}

/* ---------- ③④ 卡片 ---------- */
.search-card {
  margin-bottom: 12px;
}

.search-card :deep(.el-card__body) {
  padding: 16px 18px 0;
}

.table-card :deep(.el-card__body) {
  padding: 12px 18px 18px;
}

.pager {
  margin-top: 16px;
  justify-content: flex-end;
}

/* ---------- 单元格 ---------- */
.cell-main {
  font-size: 13px;
  color: #303133;
}

.cell-sub {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
}

.text-danger {
  color: #f56c6c;
}

.text-muted {
  color: #c0c4cc;
}

.overdue-tip {
  font-size: 11px;
  color: #f56c6c;
  margin-top: 2px;
}

/* ---------- ⑤ 弹窗 ---------- */
.form-tip {
  font-size: 12px;
  color: #909399;
  margin-top: 4px;
}

.estimate-box {
  width: 100%;
  background: #f5f7fa;
  border-radius: 6px;
  padding: 12px 14px;
}

.estimate-row {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  padding: 3px 0;
  color: #606266;
}

.estimate-row--total {
  font-size: 15px;
}

.estimate-divider {
  margin: 8px 0;
}

.estimate-note {
  font-size: 12px;
  color: #909399;
  margin-top: 6px;
}
</style>
