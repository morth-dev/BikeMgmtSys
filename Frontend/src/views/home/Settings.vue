<template>
  <!-- ===================================================================
       系统设置 (Settings.vue) —— /home/settings
       页面结构：
       ① 操作栏 action-bar   说明 + 筛选框 + 新增配置 + 保存全部(带变更数)
       ② 分组配置区 groups   每个分组一张卡片，组内每条配置一行
       ③ 新增 / 编辑弹窗     form-dialog（配置键在编辑时不可改）
       =================================================================== -->
  <div class="settings">
    <!-- ============ ① 操作栏 ============ -->
    <el-card shadow="never" class="action-card">
      <div class="action-bar">
        <div class="action-left">
          <el-input
            v-model="keyword"
            placeholder="搜索配置名称或配置键"
            :prefix-icon="Search"
            clearable
            style="width: 260px"
          />
          <el-tag type="info" effect="plain" class="count-tag">
            共 {{ flatConfigs.length }} 项配置
          </el-tag>
          <el-tag v-if="changedCount > 0" type="warning" effect="light" class="count-tag">
            {{ changedCount }} 项待保存
          </el-tag>
        </div>

        <div class="action-right">
          <el-button :icon="Refresh" @click="handleReload">重新加载</el-button>
          <el-button :icon="Plus" @click="openCreate">新增配置</el-button>
          <el-button
            type="primary"
            :icon="Check"
            :loading="saving"
            :disabled="changedCount === 0"
            @click="handleSaveAll"
          >
            保存全部
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- ============ ② 分组配置区 ============ -->
    <el-empty
      v-if="!loading && visibleGroups.length === 0"
      description="没有匹配的配置项"
    />

    <el-card
      v-for="group in visibleGroups"
      :key="group.name"
      shadow="never"
      class="group-card"
    >
      <template #header>
        <div class="group-header">
          <span class="group-title">{{ group.name }}</span>
          <span class="group-count">{{ group.items.length }} 项</span>
        </div>
      </template>

      <!-- 每条配置一行：左侧名称/说明，右侧控件与操作 -->
      <div
        v-for="item in group.items"
        :key="item.configKey"
        class="config-row"
        :class="{ 'config-row--changed': isChanged(item) }"
      >
        <!-- 左：名称 + 配置键 + 备注 -->
        <div class="config-info">
          <div class="config-name">
            <span>{{ item.configName }}</span>
            <!-- 内置项可改值不可删，用徽标说清，避免用户疑惑删除按钮为何不可用 -->
            <el-tag v-if="item.builtIn" size="small" type="warning" effect="plain">
              内置
            </el-tag>
            <el-tag v-if="isChanged(item)" size="small" type="danger" effect="light">
              未保存
            </el-tag>
          </div>
          <div class="config-meta">
            <code>{{ item.configKey }}</code>
            <span class="config-type">{{ item.valueTypeName }}</span>
            <span v-if="item.unit" class="config-unit">单位：{{ item.unit }}</span>
          </div>
          <div v-if="item.remark" class="config-remark">{{ item.remark }}</div>
        </div>

        <!-- 中：按值类型渲染不同控件 -->
        <div class="config-input">
          <!-- 布尔用开关：比填 true/false 直观，也免去大小写疑虑 -->
          <el-switch
            v-if="item.valueType === 'BOOLEAN'"
            :model-value="item.configValue === 'true'"
            active-text="是"
            inactive-text="否"
            @update:model-value="(val) => (item.configValue = String(val))"
          />

          <!-- 整数 / 小数用数字框，从控件层就挡住「输入 abc」 -->
          <!-- 注意：el-input-number 的 v-model 要求 Number，而后端存的是字符串
               （如 "3.00"）。直接 v-model 绑定字符串会触发 prop 类型告警且可能
               渲染异常，因此这里统一用 :model-value + @update:model-value 手动转换，
               内部始终以字符串为唯一真相，与后端存储形态保持一致。 -->
          <el-input-number
            v-else-if="item.valueType === 'INT'"
            :model-value="toNumber(item.configValue)"
            :min="0"
            :step="1"
            :precision="0"
            controls-position="right"
            style="width: 190px"
            @update:model-value="(val) => (item.configValue = fromNumber(val))"
          />

          <el-input-number
            v-else-if="item.valueType === 'DECIMAL'"
            :model-value="toNumber(item.configValue)"
            :min="0"
            :step="0.5"
            :precision="2"
            controls-position="right"
            style="width: 190px"
            @update:model-value="(val) => (item.configValue = fromNumber(val))"
          />

          <el-input
            v-else
            v-model="item.configValue"
            maxlength="500"
            style="width: 260px"
          />

          <span v-if="item.unit" class="input-unit">{{ item.unit }}</span>
        </div>

        <!-- 右：操作 -->
        <div class="config-actions">
          <el-button
            link
            type="info"
            :disabled="item.configValue === item.defaultValue"
            @click="handleRestore(item)"
          >
            恢复默认
          </el-button>
          <el-button link type="primary" @click="openEdit(item)">编辑</el-button>
          <el-button
            link
            type="danger"
            :disabled="item.builtIn"
            @click="handleDelete(item)"
          >
            删除
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- ============ ③ 新增 / 编辑弹窗 ============ -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.isEdit ? '编辑配置' : '新增配置'"
      width="580px"
      :close-on-click-modal="false"
      @closed="resetForm"
    >
      <el-alert
        v-if="dialog.isEdit"
        type="info"
        :closable="false"
        show-icon
        class="dialog-alert"
        title="配置键不允许修改：业务代码按配置键读取该值，改名会使对应功能失效"
      />

      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px">
        <el-form-item label="配置键" prop="configKey">
          <!-- 编辑时禁用：避免误改把引用它的功能改坏 -->
          <el-input
            v-model="form.configKey"
            :disabled="dialog.isEdit"
            placeholder="如 rent.price.per.hour（小写字母、数字、点）"
            maxlength="100"
          />
        </el-form-item>

        <el-form-item label="配置名称" prop="configName">
          <el-input v-model="form.configName" placeholder="如 租金单价" maxlength="100" />
        </el-form-item>

        <el-form-item label="分组" prop="configGroup">
          <el-select
            v-model="form.configGroup"
            filterable
            allow-create
            default-first-option
            placeholder="选择或输入新分组"
            style="width: 100%"
          >
            <el-option v-for="g in groupNames" :key="g" :label="g" :value="g" />
          </el-select>
        </el-form-item>

        <el-form-item label="值类型" prop="valueType">
          <el-select v-model="form.valueType" style="width: 100%">
            <el-option
              v-for="t in valueTypes"
              :key="t.valueType"
              :label="`${t.valueTypeName}（${t.valueType}）`"
              :value="t.valueType"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="配置值" prop="configValue">
          <el-input
            v-model="form.configValue"
            placeholder="按所选值类型填写，如 3.00 / 10 / true"
            maxlength="500"
          />
        </el-form-item>

        <el-form-item label="单位">
          <el-input v-model="form.unit" placeholder="如 元/小时、元、分钟（可留空）" maxlength="20" />
        </el-form-item>

        <el-form-item label="出厂默认值">
          <el-input
            v-model="form.defaultValue"
            placeholder="留空则与当前配置值相同，「恢复默认」按钮读取此值"
            maxlength="500"
          />
        </el-form-item>

        <el-form-item label="排序">
          <el-input-number v-model="form.sortOrder" :min="0" :step="10" controls-position="right" />
          <span class="form-hint">数字越小越靠前</span>
        </el-form-item>

        <el-form-item label="备注">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="说明该配置的影响范围，便于日后维护"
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
   ① 状态与加载
   ② 分组展示与筛选
   ③ 变更检测（决定「保存全部」提交哪些项）
   ④ 保存 / 恢复默认
   ⑤ 新增 / 编辑 / 删除
   ⑥ errorMessage：统一解析后端 {code, message}

   设计要点：
   · 配置值一律以**字符串**在前端流转，与后端存储一致，
     只在渲染控件时按 valueType 转换，避免 number/string 两种形态互相污染。
   · 「变更检测」按类型归一化比较（见 isChanged），
     否则 3.00 与 3 会被判为不同，导致误报「有未保存项」。
   ================================================== */
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Plus, Check } from '@element-plus/icons-vue'
import {
  listConfigs,
  addConfig,
  updateConfig,
  batchUpdateConfigs,
  restoreConfigDefault,
  deleteConfig,
  listValueTypes
} from '../../api/settings.js'

/* ---------- ① 状态与加载 ---------- */
const configs = ref([])
const originalValues = ref({})
const valueTypes = ref([])
const keyword = ref('')
const loading = ref(false)
const saving = ref(false)

const loadData = async () => {
  loading.value = true
  try {
    const { data } = await listConfigs()
    configs.value = data || []
    // 记下加载时的原始值，用于检测「哪些项被改过」
    const snapshot = {}
    configs.value.forEach((item) => {
      snapshot[item.configKey] = item.configValue
    })
    originalValues.value = snapshot
  } catch (error) {
    configs.value = []
    originalValues.value = {}
    ElMessage.error(errorMessage(error, '配置加载失败'))
  } finally {
    loading.value = false
  }
}

const loadValueTypes = async () => {
  try {
    const { data } = await listValueTypes()
    valueTypes.value = data || []
  } catch (error) {
    ElMessage.error(errorMessage(error, '值类型字典加载失败'))
  }
}

const handleReload = async () => {
  if (changedCount.value > 0) {
    try {
      await ElMessageBox.confirm(
        `有 ${changedCount.value} 项修改尚未保存，重新加载将丢弃这些修改。是否继续？`,
        '提示',
        { confirmButtonText: '丢弃并重载', cancelButtonText: '取消', type: 'warning' }
      )
    } catch {
      return
    }
  }
  await loadData()
  ElMessage.success('已重新加载')
}

/* ---------- ② 分组展示与筛选 ---------- */
/** 拍平（便于计数与查找） */
const flatConfigs = computed(() => configs.value)

/** 组名列表（供新增/编辑弹窗的下拉选择） */
const groupNames = computed(() => {
  const names = []
  configs.value.forEach((item) => {
    if (!names.includes(item.configGroup)) {
      names.push(item.configGroup)
    }
  })
  return names
})

/**
 * 按分组聚合，并按关键字过滤
 * 顺序沿用后端返回的 sortOrder 顺序，因此分组与组内条目的次序都稳定
 */
const visibleGroups = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  const matched = kw
    ? configs.value.filter(
        (item) =>
          item.configName.toLowerCase().includes(kw) ||
          item.configKey.toLowerCase().includes(kw)
      )
    : configs.value

  const groups = []
  const index = {}
  matched.forEach((item) => {
    if (index[item.configGroup] === undefined) {
      index[item.configGroup] = groups.length
      groups.push({ name: item.configGroup, items: [] })
    }
    groups[index[item.configGroup]].items.push(item)
  })
  return groups
})

/* ---------- ③ 变更检测 ---------- */
/**
 * 字符串 → 数字（供 el-input-number 使用）
 * 非数字或空值返回 undefined，让控件显示为空而不是 NaN
 */
const toNumber = (value) => {
  if (value === null || value === undefined || String(value).trim() === '') {
    return undefined
  }
  const num = Number(value)
  return Number.isNaN(num) ? undefined : num
}

/**
 * 数字 → 字符串（写回配置值）
 * 空值归一为空字符串，交由后端的「不能为空」校验给出明确提示
 */
const fromNumber = (value) => {
  if (value === null || value === undefined) {
    return ''
  }
  return String(value)
}

/**
 * 比较两个配置值是否等价（按类型归一化）
 *
 * 为什么不能直接字符串比较：
 * 后端存的是 "3.00"，而数字控件给出的可能是 3，
 * 直接比较会得出「3.00 ≠ 3」→ 明明没改却显示「未保存」。
 * 因此数值类型按数值比较，布尔按语义比较，其余按去空格比较。
 */
const isSameValue = (type, a, b) => {
  const left = a === null || a === undefined ? '' : String(a)
  const right = b === null || b === undefined ? '' : String(b)

  if (type === 'INT' || type === 'DECIMAL') {
    const ln = Number(left)
    const rn = Number(right)
    // 两边都能解析成数字时才按数值比，否则退回字符串比较
    if (!Number.isNaN(ln) && !Number.isNaN(rn)) {
      return ln === rn
    }
  }
  if (type === 'BOOLEAN') {
    return String(left).toLowerCase() === String(right).toLowerCase()
  }
  return left.trim() === right.trim()
}

/** 该项是否被修改过 */
const isChanged = (item) => {
  const original = originalValues.value[item.configKey]
  return !isSameValue(item.valueType, item.configValue, original)
}

/** 被修改过的项（「保存全部」只提交这些） */
const changedItems = computed(() => configs.value.filter((item) => isChanged(item)))

const changedCount = computed(() => changedItems.value.length)

/* ---------- ④ 保存 / 恢复默认 ---------- */
const handleSaveAll = async () => {
  const items = changedItems.value
  if (items.length === 0) {
    return
  }
  saving.value = true
  try {
    // 只提交变更项：未改动的项不必来回写库，也减少校验面
    await batchUpdateConfigs(
      items.map((item) => ({
        configKey: item.configKey,
        // 数字控件给出的是 number，后端按字符串存储，统一转成字符串
        configValue: String(item.configValue)
      }))
    )
    ElMessage.success(`已保存 ${items.length} 项配置`)
    // 重新加载以取得后端归一化后的值（如 3 -> 3.00）并刷新 updatedAt
    await loadData()
  } catch (error) {
    // 后端在同一事务内处理，任一项校验不通过则整体回滚，
    // 因此这里失败意味着「一项都没生效」，需明确告知用户
    ElMessage.error(
      errorMessage(error, '保存失败') + '（本次保存未生效，请修正后重试）'
    )
  } finally {
    saving.value = false
  }
}

const handleRestore = async (item) => {
  try {
    await restoreConfigDefault(item.id)
    ElMessage.success(`「${item.configName}」已恢复默认值`)
    await loadData()
  } catch (error) {
    ElMessage.error(errorMessage(error, '恢复默认失败'))
  }
}

/* ---------- ⑤ 新增 / 编辑 / 删除 ---------- */
const formRef = ref(null)
const submitting = ref(false)
const dialog = reactive({ visible: false, isEdit: false, id: null })

const createEmptyForm = () => ({
  configKey: '',
  configValue: '',
  configName: '',
  configGroup: '',
  valueType: 'DECIMAL',
  unit: '',
  defaultValue: '',
  sortOrder: 10,
  remark: ''
})

const form = reactive(createEmptyForm())

/* 与后端 KEY_PATTERN 保持一致：小写字母开头，点分小写 */
const KEY_PATTERN = /^[a-z][a-z0-9]*(\.[a-z0-9]+)*$/

const rules = {
  configKey: [
    { required: true, message: '请输入配置键', trigger: 'blur' },
    {
      validator: (rule, value, callback) => {
        if (value && !KEY_PATTERN.test(value)) {
          callback(new Error('只能由小写字母、数字和点组成，且以字母开头'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ],
  configName: [{ required: true, message: '请输入配置名称', trigger: 'blur' }],
  configGroup: [{ required: true, message: '请选择或输入分组', trigger: 'change' }],
  valueType: [{ required: true, message: '请选择值类型', trigger: 'change' }],
  configValue: [{ required: true, message: '请输入配置值', trigger: 'blur' }]
}

const openCreate = () => {
  resetForm()
  dialog.isEdit = false
  dialog.id = null
  dialog.visible = true
}

const openEdit = (item) => {
  resetForm()
  dialog.isEdit = true
  dialog.id = item.id
  Object.assign(form, {
    configKey: item.configKey,
    configValue: String(item.configValue ?? ''),
    configName: item.configName ?? '',
    configGroup: item.configGroup ?? '',
    valueType: item.valueType ?? 'DECIMAL',
    unit: item.unit ?? '',
    defaultValue: item.defaultValue ?? '',
    sortOrder: item.sortOrder ?? 0,
    remark: item.remark ?? ''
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
      // 不提交 configKey：后端拒绝修改配置键，且界面已禁用该输入
      await updateConfig(dialog.id, {
        configName: form.configName,
        configGroup: form.configGroup,
        valueType: form.valueType,
        configValue: String(form.configValue),
        unit: form.unit || null,
        defaultValue: form.defaultValue ? String(form.defaultValue) : null,
        sortOrder: form.sortOrder,
        remark: form.remark || null
      })
      ElMessage.success('配置已更新')
    } else {
      await addConfig({
        configKey: form.configKey,
        configName: form.configName,
        configGroup: form.configGroup,
        valueType: form.valueType,
        configValue: String(form.configValue),
        unit: form.unit || null,
        defaultValue: form.defaultValue ? String(form.defaultValue) : null,
        sortOrder: form.sortOrder,
        remark: form.remark || null
      })
      ElMessage.success('配置新增成功')
    }
    dialog.visible = false
    await loadData()
  } catch (error) {
    ElMessage.error(errorMessage(error, dialog.isEdit ? '保存失败' : '新增失败'))
  } finally {
    submitting.value = false
  }
}

const handleDelete = (item) => {
  ElMessageBox.confirm(
    `确定删除配置「${item.configName}」吗？删除后不可恢复。` +
      `\n若已有功能依赖此配置，相应功能将取不到值。`,
    '提示',
    { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
  )
    .then(async () => {
      try {
        await deleteConfig(item.id)
        ElMessage.success('删除成功')
        await loadData()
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
  loadValueTypes()
  loadData()
})
</script>

<style scoped>
.settings {
  max-width: 1180px;
  margin: 0 auto;
}

/* ---------- ① 操作栏 ---------- */
.action-card :deep(.el-card__body) {
  padding: 14px 18px;
}

.action-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.action-left,
.action-right {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.count-tag {
  height: 28px;
  line-height: 26px;
}

/* ---------- ② 分组配置区 ---------- */
.group-card {
  margin-top: 16px;
}

.group-header {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.group-title {
  font-weight: 600;
  color: #303133;
  font-size: 15px;
}

.group-count {
  color: #909399;
  font-size: 13px;
}

.config-row {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 14px 4px;
  border-bottom: 1px solid #f2f3f5;
}

.config-row:last-child {
  border-bottom: none;
}

/* 未保存的项整行加左侧色条，滚屏时也能一眼看到改过哪几行 */
.config-row--changed {
  background: #fdf6ec;
  border-left: 3px solid #e6a23c;
  padding-left: 12px;
  border-radius: 4px;
}

.config-info {
  flex: 1 1 320px;
  min-width: 0;
}

.config-name {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  font-weight: 500;
  color: #303133;
}

.config-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 4px;
  font-size: 12px;
  color: #909399;
  flex-wrap: wrap;
}

.config-meta code {
  background: #f5f7fa;
  padding: 1px 6px;
  border-radius: 3px;
  color: #606266;
  font-family: Consolas, Monaco, monospace;
}

.config-remark {
  margin-top: 4px;
  font-size: 12px;
  color: #a8abb2;
  line-height: 1.5;
}

.config-input {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: 0 0 auto;
}

.input-unit {
  color: #909399;
  font-size: 13px;
  min-width: 56px;
}

.config-actions {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  gap: 2px;
}

/* ---------- ③ 弹窗 ---------- */
.dialog-alert {
  margin-bottom: 16px;
}

.form-hint {
  margin-left: 10px;
  color: #909399;
  font-size: 12px;
}
</style>
