<template>
  <!-- ===================================================================
       车辆类型 (BikeType.vue) —— 车辆管理 / 车辆类型
       自上而下三块内容：
       ① 搜索栏 search-bar  类型名称模糊查询 + 新增类型
       ② 类型表格 type-table 名称、备注、该类型车辆数、操作
       ③ 新增/编辑弹窗 form-dialog（复用同一表单）
       =================================================================== -->
  <div class="bike-type">
    <!-- ============ ① 搜索栏 ============ -->
    <el-card shadow="never" class="search-card">
      <el-form :model="query" inline class="search-form" @submit.prevent="handleSearch">
        <el-form-item label="类型名称">
          <el-input
            v-model="query.name"
            placeholder="支持模糊查询"
            clearable
            style="width: 180px"
            @keyup.enter="handleSearch"
          />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" :icon="Search" @click="handleSearch">查询</el-button>
          <el-button :icon="Refresh" @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- ============ ② 类型表格 ============ -->
    <el-card shadow="never" class="table-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">车辆类型</span>
          <el-button type="primary" :icon="Plus" @click="openCreate">新增类型</el-button>
        </div>
      </template>

      <el-table
        v-loading="loading"
        :data="tableData"
        border
        stripe
        empty-text="暂无车辆类型"
        style="width: 100%"
      >
        <el-table-column prop="id" label="类型ID" width="90" align="center" />
        <el-table-column prop="name" label="类型名称" width="180" />
        <el-table-column label="车辆数" width="120" align="center">
          <template #default="{ row }">
            <!-- 有车的类型用可点击标签，点一下直接跳到车辆列表并按该类型过滤 -->
            <el-tag
              v-if="row.total > 0"
              type="primary"
              effect="light"
              class="count-tag"
              @click="goBikes(row)"
            >
              {{ row.total }} 辆
            </el-tag>
            <span v-else class="text-muted">0 辆</span>
          </template>
        </el-table-column>
        <el-table-column label="备注" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">
            <span>{{ row.remark || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button
              link
              type="danger"
              :disabled="row.total > 0"
              @click="handleDelete(row)"
            >
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- ============ ③ 新增 / 编辑弹窗 ============ -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.isEdit ? '编辑车辆类型' : '新增车辆类型'"
      width="480px"
      :close-on-click-modal="false"
      @closed="resetForm"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
        <el-form-item label="类型名称" prop="name">
          <el-input v-model="form.name" placeholder="如 山地车 / 公路车" maxlength="50" />
        </el-form-item>

        <el-form-item label="备注" prop="remark">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="可记录该类型的适用场景"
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
   ① 数据源：类型列表 + 按类型车辆数（两个接口合并成一张表）
   ② loadData：并发拉取类型与统计，以后者为准合并「车辆数」列
   ③ 前端本地筛选：类型数量少，名称模糊查询在前端完成，不额外走接口
   ④ openCreate / openEdit / handleSubmit：弹窗表单
   ⑤ handleDelete：删除（后端会二次校验该类型下是否仍有车辆）
   ⑥ errorMessage：统一解析后端 {code, message} 结构
   ================================================== */
import { ref, reactive, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Plus } from '@element-plus/icons-vue'
import { listTypes, getTypeStats, addType, updateType, deleteType } from '../../api/bike.js'

const router = useRouter()

/* ---------- ① 数据源 ---------- */
// 原始数据：类型基础信息 + 车辆数（由统计接口合并而来）
const rawData = ref([])
const loading = ref(false)

/* 把统计结果按 typeId 索引，供合并时 O(1) 取值 */
const countMap = ref({})

/* 表格最终数据：先按名称过滤，再把车辆数并进来 */
const tableData = computed(() => {
  const keyword = query.name.trim()
  return rawData.value
    .filter((item) => !keyword || (item.name || '').includes(keyword))
    .map((item) => ({ ...item, total: countMap.value[item.id] ?? 0 }))
})

const query = reactive({ name: '' })

/* ---------- ② 列表加载 ---------- */
const loadData = async () => {
  loading.value = true
  try {
    // 类型列表与统计互不依赖，并发请求减少等待
    const [typeRes, statRes] = await Promise.all([listTypes(), getTypeStats()])

    rawData.value = typeRes.data || []

    // 统计接口返回 [{ typeId, typeName, total }]，转为 { typeId: total }
    const map = {}
    ;(statRes.data || []).forEach((item) => {
      map[item.typeId] = item.total
    })
    countMap.value = map
  } catch (error) {
    rawData.value = []
    countMap.value = {}
    ElMessage.error(errorMessage(error, '车辆类型加载失败'))
  } finally {
    loading.value = false
  }
}

/* 查询：类型数量通常很少（十几条），直接在本地过滤，不再请求后端 */
const handleSearch = () => {
  // tableData 为计算属性，query.name 变化即自动重算
}

/* 重置：清空名称条件 */
const handleReset = () => {
  query.name = ''
}

/* 点击「N 辆」跳到车辆列表并按该类型过滤（车辆列表按 typeId 精确匹配） */
const goBikes = (row) => {
  router.push({ path: '/home/bike/list', query: { typeId: row.id } })
}

/* ---------- ③ 新增 / 编辑弹窗 ---------- */
const formRef = ref(null)
const submitting = ref(false)

const dialog = reactive({
  visible: false,
  isEdit: false,
  id: null
})

// 表单初始值（同时作为重置模板）
const createEmptyForm = () => ({ name: '', remark: '' })

const form = reactive(createEmptyForm())

const rules = {
  name: [
    { required: true, message: '请输入类型名称', trigger: 'blur' },
    { max: 50, message: '类型名称不能超过 50 个字符', trigger: 'blur' }
  ]
}

/* 新增：重置表单为初始值后打开 */
const openCreate = () => {
  resetForm()
  dialog.isEdit = false
  dialog.id = null
  dialog.visible = true
}

/* 编辑：回填当前行数据 */
const openEdit = (row) => {
  resetForm()
  dialog.isEdit = true
  dialog.id = row.id
  Object.assign(form, { name: row.name ?? '', remark: row.remark ?? '' })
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
    // 备注空串归一为 null，保证数据库存 NULL 而不是空字符串
    const payload = { name: form.name.trim(), remark: form.remark.trim() || null }

    if (dialog.isEdit) {
      await updateType(dialog.id, payload)
      ElMessage.success('类型已更新')
    } else {
      await addType(payload)
      ElMessage.success('类型新增成功')
    }
    dialog.visible = false
    loadData()
  } catch (error) {
    ElMessage.error(errorMessage(error, dialog.isEdit ? '保存失败' : '新增失败'))
  } finally {
    submitting.value = false
  }
}

/* ---------- ④ 删除 ---------- */
const handleDelete = (row) => {
  ElMessageBox.confirm(`确定删除类型「${row.name}」吗？删除后不可恢复。`, '提示', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning'
  })
    .then(async () => {
      try {
        await deleteType(row.id)
        ElMessage.success('删除成功')
        loadData()
      } catch (error) {
        ElMessage.error(errorMessage(error, '删除失败'))
      }
    })
    .catch(() => {}) // 用户取消，无需处理
}

/* ---------- ⑤ 错误信息解析 ---------- */
/* 后端异常统一返回 {code, message}，优先展示该 message；
   无响应（后端未启动）时给出连接提示 */
const errorMessage = (error, fallback) => {
  if (error.response) {
    return error.response.data?.message || fallback
  }
  return '无法连接服务器，请检查后端是否启动'
}

/* ---------- 初始化 ---------- */
onMounted(loadData)
</script>

<style scoped>
/* ============ 样式区说明（自上而下对应模板结构） ============
   ① 搜索栏  ② 表格卡片
   ================================================== */
.bike-type {
  max-width: 1200px;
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

/* 车辆数标签可点击，鼠标手势提示可跳转 */
.count-tag {
  cursor: pointer;
}

.count-tag:hover {
  opacity: 0.8;
}

.text-muted {
  color: #909399;
}

/* 操作列按钮之间留出间距 */
.table-card :deep(.el-table .cell .el-button + .el-button) {
  margin-left: 8px;
}
</style>
