<template>
  <!-- ===================================================================
       工作台首页 (Workbench.vue) —— 登录后默认落地页
       自上而下四块内容：
       ① 欢迎横幅 welcome-card（问候语 + 快捷租车）
       ② 统计卡片 stat-row（车辆总数/可租/进行中订单/注册用户）
       ③ 快捷功能 quick-card（宫格入口，点击跳转对应子页面）
       ④ 车辆状态图表 chart-card（暂为静态仪表盘示意）
       =================================================================== -->
  <div class="workbench">
    <!-- ① 欢迎横幅：渐变蓝底，右侧“快捷租车”一键跳租借记录 -->
    <div class="welcome-card">
      <div>
        <h2 class="welcome-title">{{ greeting }}，{{ userName }}！</h2>
        <p class="welcome-sub">欢迎使用电动自行车物联网监控系统，今天也是元气满满的一天～</p>
      </div>
      <el-button type="primary" round @click="goRent">
        快捷租车
        <el-icon class="el-icon--right"><Right /></el-icon>
      </el-button>
    </div>

    <!-- ② 统计卡片：四张卡片自适应栅格（xs 手机 / md 桌面各占比例） -->
    <el-row v-loading="loading" :gutter="16" class="stat-row">
      <el-col :xs="12" :sm="12" :md="6" v-for="item in stats" :key="item.key">
        <el-card shadow="hover" class="stat-card">
          <div class="stat-body">
            <div class="stat-icon" :style="{ background: item.bg }">
              <el-icon :size="22"><component :is="item.icon" /></el-icon>
            </div>
            <div class="stat-info">
              <div class="stat-num">{{ item.value }}</div>
              <div class="stat-label">{{ item.label }}</div>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- ③ 快捷功能：6 个入口宫格，数据在 quickActions 中配置 -->
    <el-card shadow="never" class="quick-card">
      <template #header>
        <span class="card-title">快捷功能</span>
      </template>
      <div class="quick-list">
        <div
          v-for="item in quickActions"
          :key="item.name"
          class="quick-item"
          @click="goModule(item.path)"
        >
          <div class="quick-icon" :style="{ background: item.bg }">
            <el-icon :size="20"><component :is="item.icon" /></el-icon>
          </div>
          <span>{{ item.name }}</span>
        </div>
      </div>
    </el-card>

    <!-- ④ 车辆使用状态分布：数据来自 /api/bike/stats/dist -->
    <el-card shadow="never" class="chart-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">车辆使用状态分布</span>
          <el-button link type="primary" :icon="Refresh" @click="loadStats">刷新</el-button>
        </div>
      </template>

      <div v-loading="loading" class="chart-body">
        <!-- 中心可用率仪表盘：可租车辆 ÷ 车辆总数 -->
        <div class="chart-ring">
          <el-progress
            type="dashboard"
            :percentage="availableRate"
            :width="150"
            :color="availableRateColor"
          >
            <template #default>
              <span class="chart-percent">{{ availableRate }}%</span>
              <span class="chart-label">可用率</span>
            </template>
          </el-progress>
        </div>

        <!-- 四种状态各自的车辆数与占比条 -->
        <div class="chart-legend">
          <div v-for="item in statusItems" :key="item.status" class="legend-item">
            <div class="legend-head">
              <span class="legend-dot" :style="{ background: item.color }" />
              <span class="legend-name">{{ item.statusName }}</span>
              <span class="legend-value">{{ item.total }} 辆</span>
              <span class="legend-percent">{{ percentOf(item.total) }}%</span>
            </div>
            <el-progress
              :percentage="percentOf(item.total)"
              :color="item.color"
              :show-text="false"
              :stroke-width="8"
            />
          </div>
        </div>
      </div>
    </el-card>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① userName / greeting：顶部欢迎语（用户 + 按时段问候）
   ② stats：统计卡片数据，值为 /api/bike/stats/dist 的真实统计
   ③ quickActions：快捷功能宫格配置
      —— name 显示名 | icon 图标 | bg 格底色 | path 跳转路由
      —— 就是你在主界面里看到的：车辆入库/租车登记/归还办理/…
   ④ statusItems / availableRate：车辆使用状态分布图表
   ⑤ loadStats / goRent / goModule：数据加载与跳转方法
   ================================================== */
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  Right, Van, Timer, User, TrendCharts, Location, Setting, Refresh
} from '@element-plus/icons-vue'
import { getBikeStats } from '../../api/bike.js'

const router = useRouter()

/* ---------- 当前用户 ---------- */
const userName = computed(() => {
  try {
    return JSON.parse(localStorage.getItem('user') || '{}').username || '访客'
  } catch {
    return '访客'
  }
})

/* ---------- 问候语（按当前时间） ---------- */
const greeting = computed(() => {
  const hour = new Date().getHours()
  if (hour < 6) return '凌晨好'
  if (hour < 12) return '上午好'
  if (hour < 14) return '中午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})

/* ---------- 统计卡片（真实数据来自 /api/bike/stats/dist） ---------- */
const totalBikes = ref(null)
const availableBikes = ref(null)
const loading = ref(false)

/* 接口尚未返回时展示 '—'，避免先闪一个 0 造成误解 */
const display = (value) => (value === null || value === undefined ? '—' : value)

const stats = computed(() => [
  { key: 'total', label: '车辆总数', value: display(totalBikes.value), icon: Van, bg: '#409eff' },
  { key: 'available', label: '可租车辆', value: display(availableBikes.value), icon: Location, bg: '#67c23a' },
  { key: 'renting', label: '已租出', value: display(statusTotal(1)), icon: Timer, bg: '#e6a23c' },
  { key: 'repairing', label: '维修中', value: display(statusTotal(2)), icon: Setting, bg: '#9b59b6' }
])

/* ---------- 快捷功能 ---------- */
const quickActions = [
  { name: '车辆入库', icon: Van, bg: '#409eff', path: '/home/bike/list' },
  { name: '车辆类型', icon: Setting, bg: '#9b59b6', path: '/home/bike/type' },
  { name: '租车登记', icon: Timer, bg: '#67c23a', path: '/home/rent/list' },
  { name: '归还办理', icon: Right, bg: '#e6a23c', path: '/home/rent/return' },
  { name: '用户管理', icon: User, bg: '#f56c6c', path: '/home/user/member' },
  { name: '统计报表', icon: TrendCharts, bg: '#909399', path: '/home/statistics' }
]

/* ---------- 车辆使用状态分布 ---------- */
/* 状态字典与配色（与 BikeList.vue 的状态标签语义保持一致） */
const STATUS_COLORS = { 0: '#67c23a', 1: '#e6a23c', 2: '#909399', 3: '#f56c6c' }

const statusItems = ref([])

/* 取某状态的车辆数，尚未加载时返回 null */
function statusTotal(status) {
  const hit = statusItems.value.find((item) => item.status === status)
  return hit ? hit.total : null
}

/* 占比（车辆总数为 0 时返回 0，避免除零） */
function percentOf(total) {
  const sum = totalBikes.value || 0
  if (!sum) return 0
  return Math.round((total / sum) * 100)
}

/* 可用率 = 可租车辆 ÷ 车辆总数 */
const availableRate = computed(() => {
  const sum = totalBikes.value || 0
  if (!sum) return 0
  return Math.round(((availableBikes.value || 0) / sum) * 100)
})

/* 可用率配色：≥60% 绿、≥30% 橙、其余红，一眼看出车库是否吃紧 */
const availableRateColor = computed(() => {
  if (availableRate.value >= 60) return '#67c23a'
  if (availableRate.value >= 30) return '#e6a23c'
  return '#f56c6c'
})

/* ---------- 数据加载 ---------- */
const loadStats = async () => {
  loading.value = true
  try {
    const { data } = await getBikeStats()
    totalBikes.value = data.total ?? 0
    availableBikes.value = data.available ?? 0
    // 状态项补上颜色，模板直接用
    statusItems.value = (data.items || []).map((item) => ({
      ...item,
      color: STATUS_COLORS[item.status] || '#909399'
    }))
  } catch (error) {
    ElMessage.error(
      error.response
        ? error.response.data?.message || '统计数据加载失败'
        : '无法连接服务器，请检查后端是否启动'
    )
  } finally {
    loading.value = false
  }
}

const goRent = () => router.push('/home/rent/list')
const goModule = (path) => router.push(path)

/* ---------- 初始化 ---------- */
onMounted(loadStats)
</script>

<style scoped>
/* ============ 样式区说明（自上而下对应模板结构） ============
   ① 欢迎横幅  ② 统计卡片  ③ 快捷功能宫格  ④ 状态图表
   ================================================== */
.workbench {
  max-width: 1200px;
  margin: 0 auto;
}

/* ---------- ① 欢迎横幅 ---------- */
.welcome-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: linear-gradient(135deg, #409eff 0%, #66b1ff 100%);
  border-radius: 12px;
  padding: 24px 28px;
  color: #fff;
  box-shadow: 0 6px 16px rgba(64, 158, 255, 0.3);
}

.welcome-title {
  margin: 0 0 6px;
  font-size: 22px;
}

.welcome-sub {
  margin: 0;
  font-size: 14px;
  opacity: 0.9;
}

.welcome-card :deep(.el-button) {
  border: none;
  background: #fff;
  color: #409eff;
}

.welcome-card :deep(.el-button:hover) {
  background: #f0f7ff;
  color: #409eff;
}

/* ---------- ② 统计卡片 ---------- */
.stat-row {
  margin-top: 16px;
}

.stat-card :deep(.el-card__body) {
  padding: 18px 20px;
}

.stat-body {
  display: flex;
  align-items: center;
  gap: 14px;
}

.stat-icon {
  width: 48px;
  height: 48px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  flex-shrink: 0;
}

.stat-num {
  font-size: 24px;
  font-weight: 700;
  line-height: 1.2;
  color: #303133;
}

.stat-label {
  font-size: 13px;
  color: #909399;
  margin-top: 2px;
}

/* ---------- ③ 快捷功能宫格 ---------- */
.quick-card {
  margin-top: 16px;
}

.card-title {
  font-weight: 600;
  color: #303133;
}

.quick-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: 12px;
}

.quick-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 14px;
  border-radius: 8px;
  border: 1px solid #e8eaee;
  cursor: pointer;
  transition: all 0.2s;
  color: #303133;
  font-size: 14px;
}

.quick-item:hover {
  border-color: #409eff;
  box-shadow: 0 4px 12px rgba(64, 158, 255, 0.15);
  transform: translateY(-2px);
}

.quick-icon {
  width: 34px;
  height: 34px;
  border-radius: 8px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  flex-shrink: 0;
}

/* ---------- ④ 车辆状态分布图表 ---------- */
.chart-card {
  margin-top: 16px;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.chart-body {
  display: flex;
  align-items: center;
  gap: 40px;
  flex-wrap: wrap;
}

.chart-ring {
  flex-shrink: 0;
  min-height: 150px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding-left: 8px;
}

.chart-legend {
  flex: 1;
  min-width: 280px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.legend-item {
  width: 100%;
}

.legend-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  margin-bottom: 4px;
}

.legend-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex-shrink: 0;
}

.legend-name {
  color: #303133;
}

.legend-value {
  margin-left: auto;
  font-weight: 600;
  color: #303133;
}

.legend-percent {
  width: 44px;
  text-align: right;
  color: #909399;
}

.chart-percent {
  display: block;
  font-size: 26px;
  font-weight: 700;
  color: #303133;
}

.chart-label {
  display: block;
  font-size: 13px;
  color: #909399;
  margin-top: 4px;
}
</style>
