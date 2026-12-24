<template>
  <!-- ===================================================================
       统计报表 (Statistics.vue) —— /home/statistics
       页面结构：
       ① 时间范围条 range-bar   切换统计区间（车辆概况不受其影响，已单独标注）
       ② 车辆概况 overview-card 车辆总数/状态分布/类型分布 + 利用率（全历史指标）
       ③ 租借分析 rent-card     租借单数趋势 + 月度收入趋势 + 热门车型/车辆
       ④ 收入押金 revenue-card  收入构成 + 押金流入流出
       ⑤ 维修成本 repair-card   报修量与费用趋势 + 故障类型 + 高频故障车

       无图表库：趋势图与排行均用 CSS 条形实现，与工作台风格一致。
       =================================================================== -->
  <div class="statistics">
    <!-- ============ ① 时间范围条 ============ -->
    <el-card shadow="never" class="range-bar">
      <div class="range-row">
        <div class="range-left">
          <span class="range-label">统计区间</span>
          <el-radio-group v-model="rangeType" size="small" @change="handleRangeChange">
            <el-radio-button v-for="opt in rangeOptions" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </el-radio-button>
          </el-radio-group>

          <!-- 自定义区间：选了「自定义区间」才出现，避免长期占位 -->
          <template v-if="rangeType === 'CUSTOM'">
            <el-date-picker
              v-model="customRange"
              type="daterange"
              size="small"
              unlink-panels
              range-separator="至"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              value-format="YYYY-MM-DD"
              style="margin-left: 10px; width: 260px"
              @change="handleRangeChange"
            />
          </template>

          <span v-if="currentRangeText" class="range-text">当前：{{ currentRangeText }}</span>
        </div>

        <el-button link type="primary" :icon="Refresh" :loading="loading" @click="loadAll">
          刷新
        </el-button>
      </div>
    </el-card>

    <!-- ============ ② 车辆概况与利用率 ============ -->
    <!-- 全历史指标：刻意放在时间范围条之外，并显式标注，避免误以为切范围会影响它 -->
    <el-card shadow="never" class="section-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">车辆概况与利用率</span>
          <el-tag size="small" type="info" effect="plain">全部历史（不随区间变化）</el-tag>
        </div>
      </template>

      <div v-loading="loading" class="overview-body">
        <!-- 车辆数统计 -->
        <el-row :gutter="12" class="stat-bar">
          <el-col v-for="item in bikeCards" :key="item.key" :xs="12" :sm="8" :md="4">
            <div class="stat-card">
              <div class="stat-value" :style="{ color: item.color }">{{ item.value }}</div>
              <div class="stat-label">{{ item.label }}</div>
            </div>
          </el-col>
        </el-row>

        <el-row :gutter="16">
          <!-- 利用率：分母口径已排除报废车 -->
          <el-col :xs="24" :md="10">
            <div class="util-box">
              <el-progress
                type="dashboard"
                :percentage="utilization.rate"
                :width="140"
                :color="rateColor"
              >
                <template #default>
                  <span class="util-percent">{{ utilization.rate }}%</span>
                  <span class="util-label">车辆利用率</span>
                </template>
              </el-progress>
              <div class="util-detail">
                <div class="util-line">
                  <span class="util-key">参与计算车辆</span>
                  <span class="util-val">{{ utilization.activeBikes }} 辆</span>
                </div>
                <div class="util-line">
                  <span class="util-key">累计出租时长</span>
                  <span class="util-val">{{ utilization.rentedHours }} 小时</span>
                </div>
                <div class="util-line">
                  <span class="util-key">可租总时长</span>
                  <span class="util-val">{{ utilization.availableHours }} 小时</span>
                </div>
                <div class="util-line">
                  <span class="util-key">平均每车出租</span>
                  <span class="util-val">{{ utilization.avgHoursPerBike }} 小时</span>
                </div>
              </div>
            </div>
            <div class="util-note">
              利用率 = 累计出租时长 ÷ Σ(每辆<b>未报废</b>车辆入库至今的小时数)。
              报废车已无法产生收入，不进入分母，否则会永久拖低利用率。
            </div>
          </el-col>

          <!-- 状态分布 -->
          <el-col :xs="24" :md="7">
            <div class="sub-title">使用状态分布</div>
            <div v-for="item in overview.statusDist" :key="item.status" class="bar-item">
              <div class="bar-head">
                <span class="bar-name">{{ item.statusName }}</span>
                <span class="bar-val">{{ item.total }} 辆</span>
              </div>
              <el-progress
                :percentage="percentOf(item.total, overview.totalBikes)"
                :color="statusColor(item.status)"
                :show-text="false"
                :stroke-width="8"
              />
            </div>
          </el-col>

          <!-- 类型分布 -->
          <el-col :xs="24" :md="7">
            <div class="sub-title">车型分布</div>
            <div v-for="item in overview.typeDist" :key="item.typeId" class="bar-item">
              <div class="bar-head">
                <span class="bar-name">{{ item.typeName }}</span>
                <span class="bar-val">{{ item.total }} 辆</span>
              </div>
              <el-progress
                :percentage="percentOf(item.total, overview.totalBikes)"
                color="#67c23a"
                :show-text="false"
                :stroke-width="8"
              />
            </div>
          </el-col>
        </el-row>
      </div>
    </el-card>

    <!-- ============ ③ 租借分析 ============ -->
    <el-card shadow="never" class="section-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">租借趋势与热门车型</span>
          <span class="card-note">{{ rentStats.note }}</span>
        </div>
      </template>

      <div v-loading="loading" class="overview-body">
        <el-row :gutter="12" class="stat-bar">
          <el-col v-for="item in rentCards" :key="item.key" :xs="12" :sm="8" :md="4">
            <div class="stat-card">
              <div class="stat-value" :style="{ color: item.color }">{{ item.value }}</div>
              <div class="stat-label">{{ item.label }}</div>
            </div>
          </el-col>
        </el-row>

        <el-row :gutter="16">
          <!-- 租借单数趋势（按起租时间） -->
          <el-col :xs="24" :md="12">
            <div class="sub-title">
              租借单数趋势
              <span class="sub-tag">按起租时间</span>
            </div>
            <div class="trend-box">
              <div v-for="p in rentStats.rentalTrend" :key="p.label" class="trend-col">
                <div class="trend-bar-wrap">
                  <div
                    class="trend-bar"
                    :style="{ height: barHeight(p.count, rentalMaxCount), background: '#409eff' }"
                    :title="`${p.label}：${p.count} 单`"
                  />
                </div>
                <div class="trend-count">{{ p.count || '' }}</div>
                <div class="trend-label">{{ shortLabel(p.label) }}</div>
              </div>
            </div>
          </el-col>

          <!-- 月度收入趋势（按归还时间） -->
          <el-col :xs="24" :md="12">
            <div class="sub-title">
              月度收入趋势
              <span class="sub-tag sub-tag--warn">按归还时间</span>
            </div>
            <div class="trend-box">
              <div v-for="p in rentStats.incomeTrend" :key="p.label" class="trend-col">
                <div class="trend-bar-wrap">
                  <div
                    class="trend-bar"
                    :style="{ height: barHeight(p.total, incomeMaxTotal), background: '#67c23a' }"
                    :title="`${p.label}：租金 ${p.amount} + 逾期费 ${p.amount2} = ${p.total}`"
                  />
                </div>
                <div class="trend-count">{{ p.total > 0 ? p.total : '' }}</div>
                <div class="trend-label">{{ shortLabel(p.label) }}</div>
              </div>
            </div>
          </el-col>
        </el-row>

        <el-row :gutter="16">
          <!-- 热门车型 -->
          <el-col :xs="24" :md="12">
            <div class="sub-title">热门车型（按租借次数）</div>
            <el-empty v-if="!rentStats.hotTypes?.length" description="区间内暂无租借数据" :image-size="60" />
            <div v-for="(item, i) in rentStats.hotTypes" :key="item.key" class="rank-item">
              <span class="rank-no" :class="rankClass(i)">{{ i + 1 }}</span>
              <span class="rank-name">{{ item.name }}</span>
              <span class="rank-count">{{ item.count }} 次</span>
              <span class="rank-amount">¥{{ item.amount }}</span>
            </div>
          </el-col>

          <!-- 热门车辆 -->
          <el-col :xs="24" :md="12">
            <div class="sub-title">热门车辆（按租借次数）</div>
            <el-empty v-if="!rentStats.hotBikes?.length" description="区间内暂无租借数据" :image-size="60" />
            <div v-for="(item, i) in rentStats.hotBikes" :key="item.key" class="rank-item">
              <span class="rank-no" :class="rankClass(i)">{{ i + 1 }}</span>
              <span class="rank-name">{{ item.name }}</span>
              <span class="rank-count">{{ item.count }} 次</span>
              <span class="rank-amount">¥{{ item.amount }}</span>
            </div>
          </el-col>
        </el-row>
      </div>
    </el-card>

    <!-- ============ ④ 收入与押金 ============ -->
    <el-card shadow="never" class="section-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">收入与押金统计</span>
          <span class="card-note">{{ revenueStats.note }}</span>
        </div>
      </template>

      <div v-loading="loading" class="overview-body">
        <el-row :gutter="12" class="stat-bar">
          <el-col v-for="item in revenueCards" :key="item.key" :xs="12" :sm="8" :md="4">
            <div class="stat-card">
              <div class="stat-value" :style="{ color: item.color }">{{ item.value }}</div>
              <div class="stat-label">{{ item.label }}</div>
            </div>
          </el-col>
        </el-row>

        <el-row :gutter="16">
          <!-- 收入构成 -->
          <el-col :xs="24" :md="12">
            <div class="sub-title">收入构成</div>
            <div class="bar-item">
              <div class="bar-head">
                <span class="bar-name">租金收入</span>
                <span class="bar-val">¥ {{ revenueStats.income?.rentIncome }}</span>
              </div>
              <el-progress
                :percentage="percentOf(revenueStats.income?.rentIncome, revenueStats.income?.totalIncome)"
                color="#409eff"
                :show-text="false"
                :stroke-width="10"
              />
            </div>
            <div class="bar-item">
              <div class="bar-head">
                <span class="bar-name">逾期费收入</span>
                <span class="bar-val">¥ {{ revenueStats.income?.overdueIncome }}</span>
              </div>
              <el-progress
                :percentage="percentOf(revenueStats.income?.overdueIncome, revenueStats.income?.totalIncome)"
                color="#e6a23c"
                :show-text="false"
                :stroke-width="10"
              />
            </div>
            <div class="sum-line">
              <span>营业收入合计</span>
              <span class="sum-value">¥ {{ revenueStats.income?.totalIncome }}</span>
            </div>
            <div class="sum-line sum-line--sub">
              <span>人工减免逾期费（少收）</span>
              <span class="sum-value sum-value--warn">¥ {{ revenueStats.waivedOverdue }}</span>
            </div>
          </el-col>

          <!-- 押金 -->
          <el-col :xs="24" :md="12">
            <div class="sub-title">押金流动</div>
            <div class="deposit-row">
              <div class="deposit-cell">
                <div class="deposit-val" style="color: #409eff">¥ {{ revenueStats.deposit?.collected }}</div>
                <div class="deposit-label">区间内收取</div>
                <div class="deposit-hint">起租时收取</div>
              </div>
              <div class="deposit-cell">
                <div class="deposit-val" style="color: #67c23a">¥ {{ revenueStats.deposit?.released }}</div>
                <div class="deposit-label">区间内退还</div>
                <div class="deposit-hint">归还时退还</div>
              </div>
              <div class="deposit-cell">
                <div class="deposit-val" style="color: #e6a23c">¥ {{ revenueStats.deposit?.heldNow }}</div>
                <div class="deposit-label">当前在手</div>
                <div class="deposit-hint">{{ revenueStats.deposit?.heldRentals }} 笔在租</div>
              </div>
            </div>
            <div class="util-note">
              收取与退还发生在<b>不同时点</b>（起租 / 归还），故不做相减。
              「当前在手」是时点值，即此刻仍押在租借中的押金总额。
            </div>
          </el-col>
        </el-row>
      </div>
    </el-card>

    <!-- ============ ⑤ 维修成本与故障分析 ============ -->
    <el-card shadow="never" class="section-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">维修成本与故障分析</span>
          <span class="card-note">{{ repairStats.note }}</span>
        </div>
      </template>

      <div v-loading="loading" class="overview-body">
        <el-row :gutter="12" class="stat-bar">
          <el-col v-for="item in repairCards" :key="item.key" :xs="12" :sm="8" :md="4">
            <div class="stat-card">
              <div class="stat-value" :style="{ color: item.color }">{{ item.value }}</div>
              <div class="stat-label">{{ item.label }}</div>
            </div>
          </el-col>
        </el-row>

        <el-row :gutter="16">
          <!-- 月度报修量与费用 -->
          <el-col :xs="24" :md="12">
            <div class="sub-title">
              月度维修费用趋势
              <span class="sub-tag">按报修日期</span>
            </div>
            <div class="trend-box">
              <div v-for="p in repairStats.repairTrend" :key="p.label" class="trend-col">
                <div class="trend-bar-wrap">
                  <div
                    class="trend-bar"
                    :style="{ height: barHeight(p.amount, repairMaxAmount), background: '#f56c6c' }"
                    :title="`${p.label}：${p.count} 单，费用 ${p.amount} 元`"
                  />
                </div>
                <div class="trend-count">{{ p.amount > 0 ? p.amount : '' }}</div>
                <div class="trend-label">{{ shortLabel(p.label) }}</div>
              </div>
            </div>
            <div class="util-note">
              柱高为维修费用（只含已完成的单据）。报修量含维修中的单据，
              两者口径不同故共用同一张图时以费用为柱高、单数见悬浮提示。
            </div>
          </el-col>

          <!-- 故障类型分布 -->
          <el-col :xs="24" :md="12">
            <div class="sub-title">故障类型分布</div>
            <el-empty v-if="!repairStats.faultTypes?.length" description="区间内暂无维修记录" :image-size="60" />
            <div v-for="item in repairStats.faultTypes" :key="item.key" class="rank-item">
              <span class="rank-name rank-name--wide">{{ item.name }}</span>
              <span class="rank-count">{{ item.count }} 单</span>
              <span class="rank-amount">¥{{ item.amount }}</span>
            </div>
          </el-col>
        </el-row>

        <!-- 高频故障车：判定车辆该不该报废的依据 -->
        <div class="sub-title">高频故障车辆（送修次数最多的车）</div>
        <el-empty v-if="!repairStats.hotFaultBikes?.length" description="区间内暂无维修记录" :image-size="60" />
        <div v-for="(item, i) in repairStats.hotFaultBikes" :key="item.key" class="rank-item">
          <span class="rank-no" :class="rankClass(i)">{{ i + 1 }}</span>
          <span class="rank-name">{{ item.name }}</span>
          <span class="rank-count">{{ item.count }} 次送修</span>
          <span class="rank-amount">¥{{ item.amount }}</span>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 状态：rangeType 区间类型 + 四份统计数据
   ② loadAll / loadRangeOptions：数据加载
   ③ 派生：各类统计卡片、柱高换算、占比换算
   ④ errorMessage：统一解析后端 {code, message} 结构
   ================================================== */
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import {
  getOverview,
  getRentStatistics,
  getRevenueStatistics,
  getRepairStatistics,
  listRangeOptions
} from '../../api/statistics.js'

const loading = ref(false)

/* ---------- 时间范围 ---------- */
// 默认近 12 个月：能看出完整的年度波动
const rangeType = ref('LAST_12_MONTHS')
const customRange = ref([])
const rangeOptions = ref([])

/**
 * 车辆概况（全历史，不随时间范围变化）
 * 与其余三份统计分开存放：它们的刷新时机不同，混在一起会导致
 * 切换区间时把车辆概况也一并重取。
 */
const overview = reactive({ totalBikes: 0, statusDist: [], typeDist: [] })
const utilization = reactive({
  activeBikes: 0,
  rentedHours: 0,
  availableHours: 0,
  rate: 0,
  avgHoursPerBike: 0
})

const rentStats = reactive({})
const revenueStats = reactive({})
const repairStats = reactive({})

/* ---------- 时间范围文案 ---------- */
const currentRangeText = computed(() => {
  const r = rentStats.range
  return r ? `${r.startDate} ~ ${r.endDate}` : ''
})

/* ---------- 加载 ---------- */
const loadRangeOptions = async () => {
  try {
    const { data } = await listRangeOptions()
    rangeOptions.value = data || []
  } catch (error) {
    // 字典加载失败不阻塞页面：按钮组为空但统计仍可看
    console.error(error)
  }
}

const loadAll = async () => {
  loading.value = true
  try {
    // 车辆概况与时间范围无关，单独取；其余三份共用当前区间
    const params = buildRangeParams()

    const [ov, rent, revenue, repair] = await Promise.all([
      getOverview(),
      getRentStatistics(params),
      getRevenueStatistics(params),
      getRepairStatistics(params)
    ])

    Object.assign(overview, ov.data)
    Object.assign(utilization, ov.data.utilization || {})
    Object.assign(rentStats, rent.data)
    Object.assign(revenueStats, revenue.data)
    Object.assign(repairStats, repair.data)
  } catch (error) {
    ElMessage.error(errorMessage(error, '统计数据加载失败'))
  } finally {
    loading.value = false
  }
}

/**
 * 组装区间查询参数
 * 自定义区间未选满两个日期时返回空参数，让后端用默认区间兜底，
 * 而不是传半截参数导致 400 弹错。
 */
const buildRangeParams = () => {
  if (rangeType.value === 'CUSTOM') {
    if (!Array.isArray(customRange.value) || customRange.value.length !== 2) {
      return {}
    }
    return {
      rangeType: 'CUSTOM',
      customStart: customRange.value[0],
      customEnd: customRange.value[1]
    }
  }
  return { rangeType: rangeType.value }
}

const handleRangeChange = () => {
  loadAll()
}

/* ---------- 派生：统计卡片 ---------- */
const bikeCards = computed(() => [
  { key: 'total', label: '车辆总数', value: overview.totalBikes, color: '#303133' },
  { key: 'available', label: '空闲可租', value: countOfStatus(0), color: '#67c23a' },
  { key: 'rented', label: '已租出', value: countOfStatus(1), color: '#409eff' },
  { key: 'repairing', label: '维修中', value: countOfStatus(2), color: '#e6a23c' },
  { key: 'scrapped', label: '已报废', value: countOfStatus(3), color: '#f56c6c' }
])

const rentCards = computed(() => [
  { key: 'total', label: '租借总数', value: rentStats.summary?.totalRentals ?? 0, color: '#303133' },
  { key: 'returned', label: '已归还', value: rentStats.summary?.returnedCount ?? 0, color: '#67c23a' },
  { key: 'renting', label: '租借中', value: rentStats.summary?.rentingCount ?? 0, color: '#409eff' },
  { key: 'canceled', label: '已取消', value: rentStats.summary?.canceledCount ?? 0, color: '#909399' },
  { key: 'hours', label: '累计出租小时', value: rentStats.summary?.rentedHours ?? 0, color: '#e6a23c' }
])

const revenueCards = computed(() => [
  { key: 'rent', label: '租金收入', value: `¥${revenueStats.income?.rentIncome ?? 0}`, color: '#409eff' },
  { key: 'overdue', label: '逾期费收入', value: `¥${revenueStats.income?.overdueIncome ?? 0}`, color: '#e6a23c' },
  { key: 'total', label: '营业收入', value: `¥${revenueStats.income?.totalIncome ?? 0}`, color: '#67c23a' },
  { key: 'settled', label: '已结算单数', value: revenueStats.income?.settledCount ?? 0, color: '#303133' },
  { key: 'avg', label: '客单价', value: `¥${revenueStats.income?.avgPerOrder ?? 0}`, color: '#909399' }
])

const repairCards = computed(() => [
  { key: 'count', label: '报修量', value: repairStats.summary?.repairCount ?? 0, color: '#303133' },
  { key: 'cost', label: '维修费用', value: `¥${repairStats.summary?.repairCost ?? 0}`, color: '#f56c6c' },
  { key: 'avg', label: '单均维修费', value: `¥${repairStats.summary?.avgCost ?? 0}`, color: '#e6a23c' }
])

/* ---------- 派生：图表换算 ---------- */
const rentalMaxCount = computed(() => maxOf(rentStats.rentalTrend, 'count'))
const incomeMaxTotal = computed(() => maxOf(rentStats.incomeTrend, 'total'))
const repairMaxAmount = computed(() => maxOf(repairStats.repairTrend, 'amount'))

const rateColor = computed(() => {
  const r = utilization.rate || 0
  if (r >= 50) return '#67c23a'
  if (r >= 20) return '#e6a23c'
  return '#f56c6c'
})

/** 取数组中的最大数值，用作柱高基准（为 0 时返回 1 避免除零） */
const maxOf = (list, field) => {
  if (!Array.isArray(list) || !list.length) return 1
  const max = Math.max(...list.map((i) => Number(i[field]) || 0))
  return max > 0 ? max : 1
}

/** 按比例换算柱高百分比；有值但极小时给 4% 保底，否则柱子看不见 */
const barHeight = (value, max) => {
  const v = Number(value) || 0
  if (v <= 0) return '2px'
  return `${Math.max((v / max) * 100, 4)}%`
}

/** 占比换算（分母为 0 时返回 0，避免出现 NaN） */
const percentOf = (value, total) => {
  const t = Number(total) || 0
  if (t <= 0) return 0
  return Math.round(((Number(value) || 0) / t) * 1000) / 10
}

/** 趋势图标签只显示月份，年份在跨年时才有意义，过长会挤在一起 */
const shortLabel = (label) => {
  const parts = String(label || '').split('-')
  return parts.length === 2 ? `${Number(parts[1])}月` : label
}

const countOfStatus = (status) => {
  const item = (overview.statusDist || []).find((i) => i.status === status)
  return item ? item.total : 0
}

const statusColor = (status) => {
  const map = { 0: '#67c23a', 1: '#409eff', 2: '#e6a23c', 3: '#f56c6c' }
  return map[status] || '#909399'
}

/** 前三名高亮，一眼看出主要贡献者 */
const rankClass = (i) => {
  if (i === 0) return 'rank-no--top1'
  if (i === 1) return 'rank-no--top2'
  if (i === 2) return 'rank-no--top3'
  return ''
}

/* ---------- 错误处理 ---------- */
const errorMessage = (error, fallback) => {
  if (error.response) {
    return error.response.data?.message || fallback
  }
  return '无法连接服务器，请检查后端是否启动'
}

/* ---------- 初始化 ---------- */
onMounted(async () => {
  await loadRangeOptions()
  await loadAll()
})
</script>

<style scoped>
.statistics {
  padding-bottom: 12px;
}

/* ---------- ① 时间范围条 ---------- */
.range-bar {
  margin-bottom: 12px;
}

.range-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
}

.range-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.range-label {
  font-weight: 600;
  font-size: 14px;
}

.range-text {
  font-size: 12px;
  color: #909399;
}

/* ---------- 卡片与标题 ---------- */
.section-card {
  margin-bottom: 12px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px;
}

.card-title {
  font-weight: 600;
  font-size: 15px;
}

.card-note {
  font-size: 12px;
  color: #909399;
}

.sub-title {
  font-size: 13px;
  font-weight: 600;
  color: #606266;
  margin: 10px 0 8px;
}

.sub-tag {
  font-size: 11px;
  font-weight: 400;
  color: #409eff;
  background: #ecf5ff;
  border-radius: 3px;
  padding: 1px 5px;
  margin-left: 4px;
}

.sub-tag--warn {
  color: #e6a23c;
  background: #fdf6ec;
}

/* ---------- ② 统计卡片 ---------- */
.stat-bar {
  margin-bottom: 8px;
}

.stat-card {
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 12px 8px;
  text-align: center;
  margin-bottom: 8px;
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

/* ---------- 利用率 ---------- */
.util-box {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}

.util-detail {
  flex: 1;
  min-width: 150px;
}

.util-line {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  padding: 4px 0;
  border-bottom: 1px dashed #f0f0f0;
}

.util-key {
  color: #909399;
}

.util-val {
  color: #303133;
  font-weight: 500;
}

.util-percent {
  display: block;
  font-size: 20px;
  font-weight: 600;
  color: #303133;
}

.util-label {
  display: block;
  font-size: 12px;
  color: #909399;
}

.util-note {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
  margin-top: 8px;
  background: #fafafa;
  border-radius: 4px;
  padding: 6px 8px;
}

/* ---------- 条形排行 ---------- */
.bar-item {
  margin-bottom: 8px;
}

.bar-head {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  margin-bottom: 3px;
}

.bar-name {
  color: #606266;
}

.bar-val {
  color: #303133;
  font-weight: 500;
}

/* ---------- 趋势图（无图表库，用 CSS 柱状） ---------- */
.trend-box {
  display: flex;
  align-items: flex-end;
  gap: 4px;
  height: 150px;
  padding: 8px 4px 0;
  background: #fafafa;
  border-radius: 4px;
  overflow-x: auto;
}

.trend-col {
  flex: 1;
  min-width: 26px;
  display: flex;
  flex-direction: column;
  align-items: center;
  height: 100%;
}

.trend-bar-wrap {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}

.trend-bar {
  width: 60%;
  min-width: 8px;
  border-radius: 3px 3px 0 0;
  transition: height 0.3s;
}

.trend-count {
  font-size: 10px;
  color: #909399;
  height: 14px;
  line-height: 14px;
}

.trend-label {
  font-size: 10px;
  color: #909399;
  white-space: nowrap;
}

/* ---------- 排行榜 ---------- */
.rank-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 0;
  border-bottom: 1px dashed #f0f0f0;
  font-size: 13px;
}

.rank-no {
  width: 18px;
  height: 18px;
  line-height: 18px;
  text-align: center;
  border-radius: 3px;
  font-size: 11px;
  background: #f0f2f5;
  color: #909399;
  flex-shrink: 0;
}

.rank-no--top1 {
  background: #fef0f0;
  color: #f56c6c;
}

.rank-no--top2 {
  background: #fdf6ec;
  color: #e6a23c;
}

.rank-no--top3 {
  background: #ecf5ff;
  color: #409eff;
}

.rank-name {
  flex: 1;
  color: #303133;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rank-name--wide {
  flex: 2;
}

.rank-count {
  color: #909399;
  font-size: 12px;
}

.rank-amount {
  color: #67c23a;
  font-weight: 500;
  min-width: 60px;
  text-align: right;
}

/* ---------- 收入 / 押金 ---------- */
.sum-line {
  display: flex;
  justify-content: space-between;
  padding: 8px 0;
  border-top: 1px solid #ebeef5;
  font-size: 13px;
  color: #606266;
}

.sum-line--sub {
  border-top: none;
  padding-top: 0;
}

.sum-value {
  font-weight: 600;
  color: #303133;
}

.sum-value--warn {
  color: #e6a23c;
}

.deposit-row {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}

.deposit-cell {
  flex: 1;
  min-width: 100px;
  text-align: center;
  background: #fafafa;
  border-radius: 6px;
  padding: 12px 6px;
}

.deposit-val {
  font-size: 17px;
  font-weight: 600;
}

.deposit-label {
  font-size: 12px;
  color: #606266;
  margin-top: 2px;
}

.deposit-hint {
  font-size: 11px;
  color: #c0c4cc;
}
</style>
