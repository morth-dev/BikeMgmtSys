<template>
  <!-- ===================================================================
       车辆地图 (BikeMap.vue) —— 车辆管理 / 地图查看
       自上而下两块内容：
       ① 工具栏 toolbar-card   关键字 + 状态筛选 + 在线统计 + 刷新 / 定位全部
       ② 地图主体 content-card
          ├─ 左侧 map-wrap     高德地图（JS API 2.0）+ 状态图例 + 加载/失败兜底
          └─ 右侧 bike-side    带坐标车辆列表，点击可定位并打开信息窗
       =================================================================== -->
  <div class="bike-map">
    <!-- ============ ① 工具栏 ============ -->
    <el-card shadow="never" class="toolbar-card">
      <div class="toolbar">
        <div class="toolbar-left">
          <el-input
            v-model="keyword"
            placeholder="搜索车辆编号 / 品牌 / 类型 / 位置"
            :prefix-icon="Search"
            clearable
            style="width: 240px"
          />

          <el-select v-model="statusFilter" placeholder="全部状态" clearable style="width: 130px">
            <el-option
              v-for="item in STATUS_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>

          <el-tag type="info" effect="plain">
            有坐标 {{ filteredBikes.length }} / {{ bikes.length }} 辆
          </el-tag>
          <el-tag v-if="onlineCount > 0" type="success" effect="light">
            在线 {{ onlineCount }}
          </el-tag>
          <el-tag v-if="offlineCount > 0" type="warning" effect="light">
            离线 {{ offlineCount }}
          </el-tag>
        </div>

        <div class="toolbar-right">
          <el-button :icon="Refresh" :loading="loading" @click="loadBikes">刷新</el-button>
          <el-button
            type="primary"
            :icon="Aim"
            :disabled="!mapReady || filteredBikes.length === 0"
            @click="fitAll"
          >
            定位全部车辆
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- ============ ② 地图主体 ============ -->
    <el-card shadow="never" class="content-card">
      <div class="map-layout">
        <!-- ②-1 地图区 -->
        <div class="map-wrap">
          <!-- Key 未配置 / 脚本加载失败时的兜底提示 -->
          <div v-if="mapError" class="map-fallback">
            <el-alert
              type="warning"
              :closable="false"
              show-icon
              title="地图暂时无法显示"
              :description="mapError"
            />
            <div class="fallback-tip">
              配置方式：在 <code>Frontend/.env.local</code> 中填写
              <code>VITE_AMAP_KEY</code>，如控制台给 Key 绑定了安全密钥，
              还需填写 <code>VITE_AMAP_SECURITY_CODE</code>，保存后重启前端服务。
            </div>
          </div>

          <template v-else>
            <div ref="mapContainer" class="map-container"></div>

            <!-- 状态图例（悬浮在左上角） -->
            <div class="map-legend">
              <span v-for="item in STATUS_OPTIONS" :key="item.value" class="legend-item">
                <i class="legend-dot" :style="{ background: STATUS_COLORS[item.value] }"></i>
                {{ item.label }}
              </span>
            </div>

            <div v-if="mapLoading" class="map-mask">地图加载中…</div>

            <div v-if="mapReady && !loading && bikes.length === 0" class="map-empty-tip">
              暂无车辆上报过坐标，设备接入并上报后会自动出现在地图上
            </div>
          </template>
        </div>

        <!-- ②-2 右侧车辆列表 -->
        <aside class="bike-side">
          <div class="side-head">
            <span class="side-title">车辆点位</span>
            <span class="side-count">{{ filteredBikes.length }} 辆</span>
          </div>

          <el-scrollbar v-loading="loading" class="side-scroll">
            <el-empty
              v-if="!loading && filteredBikes.length === 0"
              :image-size="56"
              description="暂无带坐标的车辆"
            />

            <div
              v-for="bike in filteredBikes"
              :key="bike.id"
              :data-bike-id="bike.id"
              class="bike-item"
              :class="{ 'bike-item--active': selectedId === bike.id }"
              @click="focusBike(bike)"
            >
              <div class="bike-head">
                <span class="bike-no">{{ bike.bikeNo }}</span>
                <el-tag :type="statusTagType(bike.status)" size="small" effect="light">
                  {{ statusLabel(bike.status) }}
                </el-tag>
              </div>
              <div class="bike-meta">
                {{ bike.typeName || '—' }} · {{ bike.brand || '—' }}
              </div>
              <div class="bike-meta">
                电量 {{ bike.battery != null ? `${bike.battery}%` : '—' }}
                <span class="meta-sep">|</span>
                {{ onlineLabel(bike.iotOnline) }}
              </div>
              <div class="bike-meta">位置：{{ bike.location || '—' }}</div>
              <div class="bike-meta">最后上报：{{ formatTime(bike.lastOnlineAt) }}</div>
            </div>
          </el-scrollbar>
        </aside>
      </div>
    </el-card>
  </div>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 常量：状态字典 / 状态配色 / 地图默认中心
   ② 数据与筛选：bikes、filteredBikes、onlineCount/offlineCount
   ③ 高德地图加载与初始化：loadAMap → new AMap.Map → 控件
   ④ 打点与交互：renderMarkers / focusBike / fitAll / infoWindow
   ⑤ 异常与清理：mapError 兜底、销毁实例与信息窗
   ================================================== */
import { ref, computed, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import { Search, Refresh, Aim } from '@element-plus/icons-vue'
import { listMapBikes } from '../../api/bike.js'
import { loadAMap, getAmapConfig } from '../../utils/amap.js'

/* ---------- ① 常量 ---------- */
// 与后端 BikeService / bike.sql 保持一致
const STATUS_OPTIONS = [
  { value: 0, label: '空闲可租' },
  { value: 1, label: '已租出' },
  { value: 2, label: '维修中' },
  { value: 3, label: '已报废' }
]

// 地图打点 / 图例配色：与表格 tag 的语义色一致
const STATUS_COLORS = {
  0: '#67c23a',
  1: '#e6a23c',
  2: '#909399',
  3: '#f56c6c'
}

// 尚无车辆上报坐标时的默认视野（天津工业大学东1门附近：天津市西青区宾水西道延长线399号）
const DEFAULT_CENTER = { lng: 117.118138, lat: 39.068367 }
const DEFAULT_ZOOM = 15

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

// 设备在线三态：1在线 / 0离线 / null未装设备（映射自 device.online）
const onlineLabel = (iotOnline) => {
  if (iotOnline === 1) return '设备在线'
  if (iotOnline === 0) return '设备离线'
  return '未装设备'
}

const formatTime = (value) => {
  if (!value) return '—'
  const text = String(value).replace('T', ' ')
  return text.length >= 19 ? text.slice(0, 19) : text
}

const formatCoord = (value) => {
  const num = Number(value)
  return Number.isFinite(num) ? num.toFixed(6) : '—'
}

// 信息窗内容是 HTML 字符串，所有字段必须转义，避免车辆备注等文本破坏结构
const escapeHtml = (value) =>
  String(value ?? '').replace(/[&<>"']/g, (char) => {
    const map = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }
    return map[char]
  })

/* ---------- ② 数据与筛选 ---------- */
const bikes = ref([])
const loading = ref(false)
const keyword = ref('')
const statusFilter = ref(null)
const selectedId = ref(null)

const filteredBikes = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  const hasStatus =
    statusFilter.value !== null &&
    statusFilter.value !== undefined &&
    statusFilter.value !== ''

  return bikes.value.filter((bike) => {
    if (hasStatus && bike.status !== statusFilter.value) return false
    if (!kw) return true
    return [bike.bikeNo, bike.brand, bike.typeName, bike.location].some((field) =>
      String(field || '').toLowerCase().includes(kw)
    )
  })
})

const onlineCount = computed(
  () => filteredBikes.value.filter((bike) => bike.iotOnline === 1).length
)
const offlineCount = computed(
  () => filteredBikes.value.filter((bike) => bike.iotOnline === 0).length
)

const loadBikes = async () => {
  loading.value = true
  try {
    const { data } = await listMapBikes()
    bikes.value = Array.isArray(data) ? data : []
  } catch (error) {
    bikes.value = []
    ElMessage.error(errorMessage(error, '车辆地图数据加载失败'))
  } finally {
    loading.value = false
  }
}

/* ---------- ③ 地图加载与初始化 ---------- */
const mapContainer = ref(null)
const mapLoading = ref(false)
const mapError = ref('')
const mapReady = ref(false)

const amapConfig = getAmapConfig()

let AMapNS = null // 高德命名空间（window.AMap）
let mapInstance = null // 地图实例
let infoWindow = null // 复用一个信息窗，避免重复创建
let markers = [] // 当前渲染的 Marker 数组
let hasFitted = false // 是否已做过首次「自适应视野」

const initMap = async () => {
  mapLoading.value = true
  mapError.value = ''
  try {
    AMapNS = await loadAMap()
    await nextTick()
    if (!mapContainer.value) {
      throw new Error('地图容器尚未渲染')
    }

    mapInstance = new AMapNS.Map(mapContainer.value, {
      zoom: DEFAULT_ZOOM,
      center: [DEFAULT_CENTER.lng, DEFAULT_CENTER.lat],
      resizeEnable: true,
      viewMode: '2D'
    })

    // 插件在 amap.js 的 script URL 中通过 plugin= 参数加载，做空值保护防插件未就绪
    if (AMapNS.Scale) {
      mapInstance.addControl(new AMapNS.Scale())
    }
    if (AMapNS.ToolBar) {
      mapInstance.addControl(
        new AMapNS.ToolBar({ position: { top: '12px', right: '12px' } })
      )
    }

    mapReady.value = true
  } catch (error) {
    mapError.value = error?.message || '高德地图加载失败'
    if (mapInstance) {
      mapInstance.destroy()
      mapInstance = null
    }
    mapReady.value = false
  } finally {
    mapLoading.value = false
  }
}

/* ---------- ④ 打点与交互 ---------- */
const buildMarkerContent = (bike) => {
  const color = STATUS_COLORS[bike.status] || '#409eff'
  return (
    '<div style="display:flex;align-items:center;justify-content:center;' +
    'width:30px;height:30px;border-radius:50%;' +
    `background:${color};border:2px solid #fff;` +
    'box-shadow:0 2px 8px rgba(0,0,0,.35);color:#fff;font-size:15px;cursor:pointer;">🚲</div>'
  )
}

const buildInfoContent = (bike) => `
  <div style="min-width:210px;font-size:13px;line-height:1.8;color:#303133;">
    <div style="font-weight:600;font-size:14px;margin-bottom:4px;">${escapeHtml(bike.bikeNo)}</div>
    <div>状态：${escapeHtml(statusLabel(bike.status))}</div>
    <div>类型 / 品牌：${escapeHtml(bike.typeName || '—')} / ${escapeHtml(bike.brand || '—')}</div>
    <div>电量：${bike.battery != null ? `${escapeHtml(bike.battery)}%` : '—'}</div>
    <div>停放位置：${escapeHtml(bike.location || '—')}</div>
    <div>坐标：${formatCoord(bike.lng)}, ${formatCoord(bike.lat)}</div>
    <div>最后上报：${escapeHtml(formatTime(bike.lastOnlineAt))}</div>
  </div>
`

const renderMarkers = () => {
  if (!mapInstance || !AMapNS) return

  if (markers.length > 0) {
    mapInstance.remove(markers)
    markers = []
  }
  if (infoWindow) {
    infoWindow.close()
  }
  if (
    selectedId.value != null &&
    !filteredBikes.value.some((bike) => bike.id === selectedId.value)
  ) {
    selectedId.value = null
  }

  filteredBikes.value.forEach((bike) => {
    const lng = Number(bike.lng)
    const lat = Number(bike.lat)
    if (!Number.isFinite(lng) || !Number.isFinite(lat)) return

    const marker = new AMapNS.Marker({
      position: [lng, lat],
      content: buildMarkerContent(bike),
      anchor: 'center',
      title: `${bike.bikeNo || ''} · ${statusLabel(bike.status)}`,
      zIndex: 100
    })
    marker.on('click', () => focusBike(bike))
    mapInstance.add(marker)
    markers.push(marker)
  })

  // 首次数据加载完成后自动缩放到能看到全部车辆
  if (!hasFitted && markers.length > 0) {
    hasFitted = true
    nextTick(() => fitAll())
  }
}

const focusBike = (bike) => {
  selectedId.value = bike.id

  const lng = Number(bike.lng)
  const lat = Number(bike.lat)

  if (mapInstance && AMapNS && Number.isFinite(lng) && Number.isFinite(lat)) {
    mapInstance.setZoomAndCenter(16, [lng, lat])

    if (!infoWindow) {
      infoWindow = new AMapNS.InfoWindow({ offset: new AMapNS.Pixel(0, -16) })
    }
    infoWindow.setContent(buildInfoContent(bike))
    infoWindow.open(mapInstance, [lng, lat])
  }

  // 右侧列表对应项滚动到可见
  nextTick(() => {
    const item = document.querySelector(`[data-bike-id="${bike.id}"]`)
    item?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
  })
}

const fitAll = () => {
  if (!mapInstance || !AMapNS) return

  if (markers.length === 0) {
    mapInstance.setZoomAndCenter(DEFAULT_ZOOM, [DEFAULT_CENTER.lng, DEFAULT_CENTER.lat])
    return
  }
  mapInstance.setFitView(markers, false, [60, 60, 60, 60], 16)
}

/* ---------- ⑤ 异常与清理 ---------- */
const errorMessage = (error, fallback) => {
  if (error.response) {
    return error.response.data?.message || fallback
  }
  return '无法连接服务器，请检查后端是否已启动'
}

// 数据 / 筛选 / 地图就绪状态变化时重绘点位
watch([filteredBikes, mapReady], () => {
  if (mapReady.value && !mapError.value) {
    renderMarkers()
  }
})

onMounted(() => {
  loadBikes()

  if (!amapConfig.configured) {
    mapError.value =
      '未配置高德地图 Key：请在 Frontend/.env.local 中填写 VITE_AMAP_KEY 后重启前端服务'
    return
  }
  initMap()
})

onBeforeUnmount(() => {
  if (infoWindow) {
    infoWindow.close()
    infoWindow = null
  }
  if (mapInstance) {
    mapInstance.destroy()
    mapInstance = null
  }
  markers = []
  mapReady.value = false
})
</script>

<style scoped>
/* ============ 样式区说明 ============
   ① 页面与工具栏  ② 地图布局  ③ 地图容器与浮层  ④ 右侧车辆列表
   ==================================== */
.bike-map {
  max-width: 1400px;
  margin: 0 auto;
}

/* ---------- ① 工具栏 ---------- */
.toolbar-card :deep(.el-card__body) {
  padding: 14px 18px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.toolbar-left,
.toolbar-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

/* ---------- ② 地图布局 ---------- */
.content-card {
  margin-top: 16px;
}

.content-card :deep(.el-card__body) {
  padding: 14px;
}

.map-layout {
  display: flex;
  gap: 12px;
  height: calc(100vh - 238px);
  min-height: 480px;
}

/* ---------- ③ 地图容器与浮层 ---------- */
.map-wrap {
  position: relative;
  flex: 1;
  min-width: 0;
  height: 100%;
  border-radius: 6px;
  overflow: hidden;
  background: #eef2f6;
}

.map-container {
  width: 100%;
  height: 100%;
}

.map-fallback {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14px;
  padding: 24px;
}

.map-fallback :deep(.el-alert) {
  max-width: 560px;
}

.fallback-tip {
  max-width: 560px;
  color: #909399;
  font-size: 13px;
  line-height: 1.8;
}

.fallback-tip code {
  background: #f5f7fa;
  padding: 1px 6px;
  border-radius: 3px;
  color: #606266;
  font-family: Consolas, Monaco, monospace;
}

.map-legend {
  position: absolute;
  top: 12px;
  left: 12px;
  z-index: 5;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 6px 12px;
  background: rgba(255, 255, 255, 0.94);
  border-radius: 4px;
  box-shadow: 0 1px 6px rgba(0, 0, 0, 0.15);
  font-size: 12px;
  color: #606266;
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.legend-dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  display: inline-block;
}

.map-mask {
  position: absolute;
  inset: 0;
  z-index: 6;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(255, 255, 255, 0.75);
  color: #606266;
  font-size: 14px;
}

.map-empty-tip {
  position: absolute;
  left: 50%;
  bottom: 24px;
  transform: translateX(-50%);
  z-index: 5;
  padding: 8px 16px;
  background: rgba(255, 255, 255, 0.94);
  border-radius: 4px;
  box-shadow: 0 1px 6px rgba(0, 0, 0, 0.15);
  color: #909399;
  font-size: 13px;
  white-space: nowrap;
}

/* ---------- ④ 右侧车辆列表 ---------- */
.bike-side {
  flex: 0 0 310px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 1px solid #eef0f4;
  border-radius: 6px;
  overflow: hidden;
}

.side-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 12px 14px;
  border-bottom: 1px solid #f0f2f5;
}

.side-title {
  font-weight: 600;
  color: #303133;
  font-size: 14px;
}

.side-count {
  color: #909399;
  font-size: 12px;
}

.side-scroll {
  flex: 1;
  min-height: 0;
}

.side-scroll :deep(.el-scrollbar__wrap) {
  padding: 10px;
}

.bike-item {
  padding: 10px 12px;
  margin-bottom: 8px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  cursor: pointer;
  transition: border-color 0.2s, background 0.2s, box-shadow 0.2s;
}

.bike-item:hover {
  border-color: #c6e2ff;
  background: #f5faff;
}

.bike-item--active {
  border-color: #409eff;
  background: #ecf5ff;
  box-shadow: 0 0 0 2px rgba(64, 158, 255, 0.12);
}

.bike-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
}

.bike-no {
  font-weight: 600;
  color: #303133;
  font-size: 14px;
}

.bike-meta {
  color: #909399;
  font-size: 12px;
  line-height: 1.7;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.meta-sep {
  margin: 0 4px;
  color: #dcdfe6;
}

/* 窄屏：上下排布，地图在上、列表在下 */
@media (max-width: 900px) {
  .map-layout {
    flex-direction: column;
    height: auto;
    min-height: 0;
  }

  .map-wrap {
    flex: none;
    height: 420px;
  }

  .bike-side {
    flex: none;
    max-height: 280px;
  }
}
</style>
