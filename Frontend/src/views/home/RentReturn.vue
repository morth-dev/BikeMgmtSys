<template>
  <!-- ===================================================================
       归还管理 (RentReturn.vue) —— /home/rent/return
       与「租借记录」的区别：
         · 只显示「租借中」的记录（已归还/已取消无需处理）
         · 按应还时间升序，逾期的排在最前 → 天然是一张催还清单
         · 核心操作是「归还结算」，带实时金额与减免

       页面结构：
       ① 汇总提示 alert       在借 N 笔、其中逾期 M 笔
       ② 费率提示条 rate-bar  与租借页一致（结算口径需一眼可见）
       ③ 快捷筛选 quick-filter 全部 / 已逾期 / 今日到期
       ④ 在借清单 table       逾期行高亮，显示逾期时长
       ⑤ 归还结算弹窗 dialog  实时金额 + 逾期费减免（需填原因）
       ⑥ 续租弹窗
       =================================================================== -->
  <div class="rent-return">
    <!-- ============ ① 汇总提示 ============ -->
    <el-alert
      :type="overdueCount > 0 ? 'warning' : 'success'"
      :closable="false"
      show-icon
      class="summary-bar"
    >
      <template #title>
        <span v-if="overdueCount > 0">
          当前 <strong>{{ rows.length }}</strong> 笔在借，其中
          <strong class="text-danger">{{ overdueCount }}</strong> 笔已逾期，请优先联系会员催还
        </span>
        <span v-else>
          当前 <strong>{{ rows.length }}</strong> 笔在借，暂无逾期的租借
        </span>
      </template>
    </el-alert>

    <!-- ============ ② 费率提示条 ============ -->
    <el-alert type="info" :closable="false" class="rate-bar">
      <template #default>
        <span class="rate-title">结算口径</span>
        <el-tag effect="plain" class="rate-tag">
          租金 {{ stats.pricePerHour }} 元/小时（不足 1 小时按 1 小时计）
        </el-tag>
        <el-tag effect="plain" type="warning" class="rate-tag">
          逾期 {{ stats.overdueRate }} 元/小时
        </el-tag>
        <el-tag effect="plain" class="rate-tag">
          逾期 {{ stats.overdueGraceMinutes }} 分钟内不收费
        </el-tag>
        <el-tag effect="plain" type="success" class="rate-tag">
          押金 {{ stats.depositStandard }} 元，归还时全额退还
        </el-tag>
      </template>
    </el-alert>

    <!-- ============ ③ 快捷筛选 ============ -->
    <el-card shadow="never" class="search-card">
      <div class="filter-bar">
        <el-radio-group v-model="filterMode">
          <el-radio-button value="all">全部在借（{{ rows.length }}）</el-radio-button>
          <el-radio-button value="overdue">已逾期（{{ overdueCount }}）</el-radio-button>
          <el-radio-button value="dueSoon">24 小时内到期（{{ dueSoonCount }}）</el-radio-button>
        </el-radio-group>

        <div class="filter-right">
          <el-input
            v-model="keyword"
            placeholder="搜索单号 / 会员 / 车辆"
            :prefix-icon="Search"
            clearable
            style="width: 230px"
          />
          <el-button :icon="Refresh" @click="loadAll">刷新</el-button>
        </div>
      </div>
    </el-card>

    <!-- ============ ④ 在借清单 ============ -->
    <el-card shadow="never" class="table-card">
      <el-table
        v-loading="loading"
        :data="filteredRows"
        :row-class-name="rowClassName"
        stripe
        style="width: 100%"
      >
        <el-table-column prop="rentNo" label="租借单号" width="140" />

        <el-table-column label="会员（催还联系方式）" min-width="190">
          <template #default="{ row }">
            <div class="cell-main">
              {{ row.memberName || '—' }}
              <el-tag v-if="row.memberLevelName" size="small" effect="plain">
                {{ row.memberLevelName }}
              </el-tag>
            </div>
            <div class="cell-sub">
              <el-icon><Phone /></el-icon>
              {{ row.memberPhone || '—' }}
            </div>
          </template>
        </el-table-column>

        <el-table-column label="车辆" min-width="150">
          <template #default="{ row }">
            <div class="cell-main">{{ row.bikeNo || '—' }}</div>
            <div class="cell-sub">{{ row.typeName || '' }} {{ row.brand || '' }}</div>
          </template>
        </el-table-column>

        <el-table-column label="起租时间" width="150">
          <template #default="{ row }">
            <span class="cell-sub">{{ formatTime(row.rentTime) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="应还时间" width="150">
          <template #default="{ row }">
            <span :class="isOverdue(row) ? 'text-danger cell-main' : 'cell-sub'">
              {{ formatTime(row.dueTime) }}
            </span>
          </template>
        </el-table-column>

        <el-table-column label="已租 / 逾期" width="150">
          <template #default="{ row }">
            <div class="cell-main">{{ row.preview?.elapsedHours ?? 0 }} 小时</div>
            <div v-if="isOverdue(row)" class="cell-sub text-danger">
              已逾期 {{ formatOverdue(row.preview.overdueMinutes) }}
            </div>
            <div v-else class="cell-sub text-success">正常使用中</div>
          </template>
        </el-table-column>

        <el-table-column label="预估费用" width="160">
          <template #default="{ row }">
            <div class="cell-main">
              合计 {{ money((row.preview?.rentFee || 0) + (row.preview?.overdueFee || 0)) }} 元
            </div>
            <div class="cell-sub">
              租金 {{ money(row.preview?.rentFee) }}
              <span v-if="toNum(row.preview?.overdueFee) > 0" class="text-danger">
                + 逾期 {{ money(row.preview.overdueFee) }}
              </span>
            </div>
            <div v-if="row.preview?.withinGrace" class="cell-sub text-success">
              宽限期内，不记逾期费
            </div>
          </template>
        </el-table-column>

        <el-table-column label="押金 / 应退" width="130">
          <template #default="{ row }">
            <div class="cell-sub">押金 {{ money(row.deposit) }}</div>
            <div class="cell-main">
              应退 {{ money(row.preview?.refundDeposit) }}
            </div>
            <div v-if="toNum(row.preview?.extraPayable) > 0" class="cell-sub text-danger">
              需补缴 {{ money(row.preview.extraPayable) }}
            </div>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="150" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openReturn(row)">归还结算</el-button>
            <el-button link type="warning" @click="openExtend(row)">续租</el-button>
          </template>
        </el-table-column>

        <template #empty>
          <el-empty description="当前没有在借的车辆" />
        </template>
      </el-table>
    </el-card>

    <!-- ============ ⑤ 归还结算弹窗 ============ -->
    <el-dialog
      v-model="returnDialog.visible"
      title="归还结算"
      width="660px"
      :close-on-click-modal="false"
      @closed="resetReturnForm"
    >
      <template v-if="returnDialog.row">
        <!-- 会员与车辆信息（办理时需核对，避免归还错车） -->
        <el-descriptions :column="2" border size="small" class="return-info">
          <el-descriptions-item label="租借单号">{{ returnDialog.row.rentNo }}</el-descriptions-item>
          <el-descriptions-item label="会员">
            {{ returnDialog.row.memberName }}（{{ returnDialog.row.memberPhone }}）
          </el-descriptions-item>
          <el-descriptions-item label="车辆">{{ returnDialog.row.bikeNo }}</el-descriptions-item>
          <el-descriptions-item label="起租时间">
            {{ formatTime(returnDialog.row.rentTime) }}
          </el-descriptions-item>
          <el-descriptions-item label="应还时间">
            {{ formatTime(returnDialog.row.dueTime) }}
          </el-descriptions-item>
          <el-descriptions-item label="当前时间">
            {{ nowText }}
          </el-descriptions-item>
        </el-descriptions>

        <!-- 实时结算金额：来自后端预览接口，与最终结算同一套算法 -->
        <div v-loading="previewLoading" class="settle-box">
          <div class="settle-title">
            结算明细
            <el-tag v-if="preview?.overdue" size="small" type="danger" effect="plain">
              已逾期 {{ formatOverdue(preview.overdueMinutes) }}
            </el-tag>
            <el-tag v-else size="small" type="success" effect="plain">未逾期</el-tag>
          </div>

          <div class="settle-row">
            <span>计费时长</span>
            <strong>{{ preview?.elapsedHours ?? 0 }} 小时（不足 1 小时按 1 小时计）</strong>
          </div>
          <div class="settle-row">
            <span>租金</span>
            <strong>{{ money(preview?.rentFee) }} 元</strong>
          </div>
          <div class="settle-row">
            <span>
              逾期费
              <el-tag v-if="preview?.withinGrace" size="small" type="success" effect="plain">
                宽限期内
              </el-tag>
            </span>
            <strong :class="{ 'text-danger': toNum(preview?.overdueFee) > 0 }">
              {{ money(preview?.overdueFee) }} 元
            </strong>
          </div>

          <el-divider class="settle-divider" />

          <div class="settle-row">
            <span>收取押金</span>
            <strong>{{ money(returnDialog.row.deposit) }} 元</strong>
          </div>
          <div class="settle-row settle-row--total">
            <span>应退押金</span>
            <strong class="text-success">{{ money(effectiveRefund) }} 元</strong>
          </div>
          <div v-if="showShortfall" class="settle-warn">
            ⚠ 逾期费（{{ money(effectiveOverdueFee) }} 元）超过押金，
            押金不足抵扣，会员需另行补缴
            <strong>{{ money(shortfall) }} 元</strong>
          </div>
          <div class="settle-note">
            押金按「全额退还模式」处理：归还即释放本次押金，逾期费从退款中抵扣。
          </div>
        </div>

        <!-- 逾期费减免：默认收起，避免误操作 -->
        <el-form label-width="110px" class="return-form">
          <el-form-item label="减免逾期费">
            <el-switch v-model="returnForm.waive" :disabled="toNum(preview?.overdueFee) <= 0" />
            <span v-if="toNum(preview?.overdueFee) <= 0" class="form-tip">
              当前无逾期费，无需减免
            </span>
          </el-form-item>

          <template v-if="returnForm.waive">
            <el-form-item label="减免金额">
              <el-input-number
                v-model="returnForm.waiveFee"
                :min="0"
                :max="toNum(preview?.overdueFee)"
                :precision="2"
                :step="1"
                controls-position="right"
              />
              <span class="form-tip">最多可减免 {{ money(preview?.overdueFee) }} 元</span>
            </el-form-item>
            <!-- 减免是「少收钱」的操作，强制填原因才能留痕 -->
            <el-form-item label="减免原因" required>
              <el-input
                v-model="returnForm.waiveReason"
                type="textarea"
                :rows="2"
                maxlength="255"
                show-word-limit
                placeholder="必填。如：系统故障导致超时、会员提前告知并已协商"
              />
            </el-form-item>
          </template>

          <el-form-item label="归还备注">
            <el-input v-model="returnForm.remark" maxlength="255" placeholder="可留空" />
          </el-form-item>
        </el-form>
      </template>

      <template #footer>
        <el-button @click="returnDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleReturn">
          确认归还
        </el-button>
      </template>
    </el-dialog>

    <!-- ============ ⑥ 续租弹窗 ============ -->
    <el-dialog v-model="extendDialog.visible" title="续租" width="460px">
      <template v-if="extendDialog.row">
        <p class="extend-line">
          租借单号：<strong>{{ extendDialog.row.rentNo }}</strong>
          （{{ extendDialog.row.bikeNo }}）
        </p>
        <p class="extend-line">
          当前应还时间：<strong>{{ formatTime(extendDialog.row.dueTime) }}</strong>
        </p>
        <el-form label-width="100px">
          <el-form-item label="延长时长">
            <el-input-number
              v-model="extendHours"
              :min="1"
              :max="stats.maxRentHours"
              controls-position="right"
            />
            <span class="form-tip">小时</span>
          </el-form-item>
          <el-form-item label="续租后应还">
            <strong>{{ extendedDueTime }}</strong>
          </el-form-item>
        </el-form>
        <el-alert
          type="info"
          :closable="false"
          show-icon
          :title="`续租后总时长不得超过 ${stats.maxRentHours} 小时（含已租时长）`"
        />
      </template>
      <template #footer>
        <el-button @click="extendDialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleExtend">确认续租</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 数据加载
   ② 筛选（全部 / 逾期 / 24小时内到期）
   ③ 归还结算（含预览、减免、补缴提示）
   ④ 续租
   ⑤ 工具函数

   设计要点：
   · 结算金额一律由后端 preview 接口给出，前端不做任何金额推算 ——
     还款涉及钱，只能有一个权威算法。
   · 减免开关默认关闭，且幅度受限于后端算出的逾期费上限；
     减免必须填原因（后端也会强制校验，前端先拦一道是为了少一次往返）。
   · 逾期不单独存字段，而是由 status=0 且 due_time < now 推导，
     与后端口径一致，避免「状态字段过期」的经典问题。
   ================================================== */
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Search, Refresh, Phone } from '@element-plus/icons-vue'
import {
  listRentingRecords,
  previewReturn,
  returnBike,
  extendRent,
  getRentStats
} from '../../api/rent.js'

/* ---------- ① 数据加载 ---------- */
const rows = ref([])
const loading = ref(false)
const stats = reactive({
  pricePerHour: 0,
  depositStandard: 0,
  overdueRate: 0,
  overdueGraceMinutes: 10,
  maxRentHours: 72
})

/** 当前时间文案（打开弹窗时刷新，让前台能自行核对系统时间） */
const nowText = ref(formatTime(new Date().toISOString()))

const loadAll = async () => {
  loading.value = true
  try {
    const [listRes, statRes] = await Promise.all([listRentingRecords(), getRentStats()])
    rows.value = listRes.data || []
    Object.assign(stats, statRes.data || {})
  } catch (error) {
    rows.value = []
    ElMessage.error(errorMessage(error, '在借清单加载失败'))
  } finally {
    loading.value = false
  }
}

/* ---------- ② 筛选 ---------- */
const filterMode = ref('all')
const keyword = ref('')

const isOverdue = (row) => row.preview && row.preview.overdue === true

const overdueCount = computed(() => rows.value.filter(isOverdue).length)

/**
 * 24 小时内到期（含已逾期）
 * 用于提前提醒，避免「刚好超时」的争执
 */
const dueSoonCount = computed(
  () =>
    rows.value.filter((r) => {
      const due = new Date(r.dueTime).getTime()
      const now = Date.now()
      return due - now <= 24 * 3600 * 1000
    }).length
)

const filteredRows = computed(() => {
  let list = rows.value

  if (filterMode.value === 'overdue') {
    list = list.filter(isOverdue)
  } else if (filterMode.value === 'dueSoon') {
    list = list.filter((r) => new Date(r.dueTime).getTime() - Date.now() <= 24 * 3600 * 1000)
  }

  const kw = keyword.value.trim().toLowerCase()
  if (kw) {
    list = list.filter((r) => {
      const text = [r.rentNo, r.memberName, r.memberPhone, r.bikeNo]
        .filter(Boolean)
        .join(' ')
        .toLowerCase()
      return text.includes(kw)
    })
  }
  return list
})

// filterMode / keyword 均为 computed 的依赖，变化即自动重算，无需手动触发

/** 逾期行整行标红，扫一眼就知道该先处理谁 */
const rowClassName = ({ row }) => (isOverdue(row) ? 'row-overdue' : '')

/* ---------- ③ 归还结算 ---------- */
const returnDialog = reactive({ visible: false, row: null })
const preview = ref(null)
const previewLoading = ref(false)
const submitting = ref(false)
const returnForm = reactive({ waive: false, waiveFee: 0, waiveReason: '', remark: '' })

const openReturn = async (row) => {
  returnDialog.row = row
  returnForm.waive = false
  returnForm.waiveFee = 0
  returnForm.waiveReason = ''
  returnForm.remark = ''
  preview.value = null
  nowText.value = formatTime(new Date().toISOString())
  returnDialog.visible = true
  await loadPreview(row.id)
}

/** 拉取后端结算预览（与最终结算同一算法） */
const loadPreview = async (id) => {
  previewLoading.value = true
  try {
    const { data } = await previewReturn(id)
    preview.value = data
    // 减免金额默认取全额，可由用户下调（而非默认 0 让用户以为没生效）
    returnForm.waiveFee = toNum(data.overdueFee)
  } catch (error) {
    preview.value = null
    ElMessage.error(errorMessage(error, '结算预览加载失败'))
  } finally {
    previewLoading.value = false
  }
}

/** 实际计入的逾期费（考虑减免开关） */
const effectiveOverdueFee = computed(() => {
  const original = toNum(preview.value?.overdueFee)
  if (!returnForm.waive) return original
  const waived = Math.min(toNum(returnForm.waiveFee), original)
  return Math.max(0, original - waived)
})

/** 实际应退押金 = 押金 - 实际逾期费，不足为 0 */
const effectiveRefund = computed(() => {
  const deposit = toNum(returnDialog.row?.deposit)
  return Math.max(0, deposit - effectiveOverdueFee.value)
})

const shortfall = computed(() =>
  Math.max(0, effectiveOverdueFee.value - toNum(returnDialog.row?.deposit))
)

const showShortfall = computed(() => shortfall.value > 0)

const resetReturnForm = () => {
  preview.value = null
  returnDialog.row = null
}

const handleReturn = async () => {
  const row = returnDialog.row
  if (!row) return

  if (returnForm.waive && !returnForm.waiveReason.trim()) {
    ElMessage.warning('减免逾期费时必须填写减免原因')
    return
  }

  submitting.value = true
  try {
    const params = {}
    if (returnForm.waive && toNum(returnForm.waiveFee) > 0) {
      params.waiveFee = toNum(returnForm.waiveFee)
      params.waiveReason = returnForm.waiveReason.trim()
    }
    if (returnForm.remark) {
      params.remark = returnForm.remark
    }

    const { data } = await returnBike(row.id, params)
    const refund = toNum(data.refundDeposit)
    const overdue = toNum(data.overdueFee)
    let msg = `归还成功：租金 ${money(data.rentFee)} 元`
    if (overdue > 0) msg += `，逾期费 ${money(overdue)} 元`
    msg += `，退还押金 ${money(refund)} 元`
    // 补缴额取后端算好的 extraPayable，前端不自行推算金额：
    // 曾用 `押金 - 退款 - 逾期费` 来判断，但退款已被归零过，
    // 押金不足时该式恒为负数，导致补缴提醒从未显示（会员欠的钱没人知道）。
    const extra = toNum(data.preview?.extraPayable)
    if (extra > 0) {
      msg += `（押金不足抵扣，另有 ${money(extra)} 元需补缴）`
    }
    ElMessage.success(msg)

    returnDialog.visible = false
    await loadAll()
  } catch (error) {
    ElMessage.error(errorMessage(error, '归还失败'))
  } finally {
    submitting.value = false
  }
}

/* ---------- ④ 续租 ---------- */
const extendDialog = reactive({ visible: false, row: null })
const extendHours = ref(1)

const openExtend = (row) => {
  extendDialog.row = row
  extendHours.value = 1
  extendDialog.visible = true
}

const extendedDueTime = computed(() => {
  if (!extendDialog.row) return '—'
  const d = new Date(extendDialog.row.dueTime)
  d.setHours(d.getHours() + Number(extendHours.value || 0))
  return formatTime(d.toISOString())
})

const handleExtend = async () => {
  const row = extendDialog.row
  if (!row) return
  submitting.value = true
  try {
    const { data } = await extendRent(row.id, Number(extendHours.value))
    ElMessage.success(`续租成功，新的应还时间：${formatTime(data.dueTime)}`)
    extendDialog.visible = false
    await loadAll()
  } catch (error) {
    ElMessage.error(errorMessage(error, '续租失败'))
  } finally {
    submitting.value = false
  }
}

/* ---------- ⑤ 工具函数 ---------- */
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

/** 把逾期分钟数转成「X 小时 Y 分钟」，比「85 分钟」直观 */
const formatOverdue = (minutes) => {
  const m = toNum(minutes)
  if (m <= 0) return '—'
  const h = Math.floor(m / 60)
  const rest = m % 60
  if (h <= 0) return `${rest} 分钟`
  if (rest === 0) return `${h} 小时`
  return `${h} 小时 ${rest} 分钟`
}

const errorMessage = (error, fallback) => {
  if (error.response) {
    return error.response.data?.message || fallback
  }
  return '无法连接服务器，请检查后端是否启动'
}

onMounted(loadAll)
</script>

<style scoped>
.rent-return {
  max-width: 1400px;
  margin: 0 auto;
}

.summary-bar {
  margin-bottom: 12px;
}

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

.search-card {
  margin-bottom: 12px;
}

.search-card :deep(.el-card__body) {
  padding: 14px 18px;
}

.filter-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.filter-right {
  display: flex;
  align-items: center;
  gap: 10px;
}

.table-card :deep(.el-card__body) {
  padding: 12px 18px 18px;
}

/* 逾期行整行浅红底：在长列表里也能一眼定位 */
:deep(.row-overdue) {
  background: #fef0f0 !important;
}

:deep(.row-overdue:hover > td) {
  background: #fde2e2 !important;
}

.cell-main {
  font-size: 13px;
  color: #303133;
  display: flex;
  align-items: center;
  gap: 6px;
}

.cell-sub {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
  display: flex;
  align-items: center;
  gap: 4px;
}

.text-danger {
  color: #f56c6c;
}

.text-success {
  color: #67c23a;
}

/* ---------- ⑤ 归还弹窗 ---------- */
.return-info {
  margin-bottom: 14px;
}

.settle-box {
  background: #f5f7fa;
  border-radius: 6px;
  padding: 14px 16px;
  margin-bottom: 16px;
}

.settle-title {
  font-weight: 600;
  font-size: 14px;
  color: #303133;
  margin-bottom: 10px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.settle-row {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  padding: 4px 0;
  color: #606266;
}

.settle-row--total {
  font-size: 15px;
}

.settle-divider {
  margin: 10px 0;
}

.settle-note {
  font-size: 12px;
  color: #909399;
  margin-top: 8px;
}

/* 押金不足抵扣时的醒目提示 */
.settle-warn {
  margin-top: 10px;
  padding: 8px 10px;
  background: #fef0f0;
  border-left: 3px solid #f56c6c;
  border-radius: 4px;
  font-size: 12px;
  color: #f56c6c;
  line-height: 1.6;
}

.return-form {
  margin-top: 4px;
}

.form-tip {
  font-size: 12px;
  color: #909399;
  margin-left: 10px;
}

/* ---------- ⑥ 续租弹窗 ---------- */
.extend-line {
  margin: 0 0 8px;
  font-size: 13px;
  color: #606266;
}
</style>
