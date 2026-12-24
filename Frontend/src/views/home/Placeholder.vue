<template>
  <el-card shadow="never">
    <template #header>
      <span class="building-title">
        <el-icon class="building-icon"><Tools /></el-icon>
        {{ moduleName }}
      </span>
    </template>

    <el-empty description="模块建设中，敬请期待">
      <el-button type="primary" @click="$router.push('/home/workbench')">
        返回工作台
      </el-button>
    </el-empty>
  </el-card>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { Tools } from '@element-plus/icons-vue'

const route = useRoute()

/* 从路由 path 中取最后一段作为模块名，供占位提示 */
const moduleName = computed(() => {
  const seg = route.path.split('/').filter(Boolean).pop() || ''
  return seg || '该模块'
})
</script>

<!-- 说明：本文件为各业务模块的“建设中”占位页，
     子路由统一指向它；后续开发具体模块时替换为真实页面。 -->

<style scoped>
.building-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
}

.building-icon {
  color: #909399;
}
</style>
