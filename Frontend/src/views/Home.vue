<template>
  <!-- ===================================================================
       电动自行车物联网监控系统 · 登录后主界面框架 (Home.vue)
       整体结构（横向三层）：
       ┌─────────────────────────────┬───────────────────────────────┐
       │ ① 侧边栏 layout-aside       │ ② 顶栏 layout-header          │
       │    深蓝底，可折叠(64/220px)  │    折叠钮｜面包屑｜帮助/通知/头像│
       │    ├─ logo-box   系统标题    ├───────────────────────────────┤
       │    └─ el-menu   导航菜单     │ ③ 内容区 layout-main           │
       │                            │    router-view 渲染当前子页面  │
       └────────────────────────────┴───────────────────────────────┘
       =================================================================== -->
  <el-container class="app-layout">
    <!-- ============ ① 侧边栏：顶部 Logo + 导航菜单 两段式 ============ -->
    <el-aside :width="collapsed ? '64px' : '220px'" class="layout-aside">
      <!-- ①-1 Logo 区：展开显示“图标+文字”，折叠时只留图标 -->
      <div class="aside-top">
        <div class="logo-box">
          <span class="logo-icon">🚲</span>
          <transition name="fade">
            <span v-if="!collapsed" class="logo-text">电动自行车物联网监控系统</span>
          </transition>
        </div>
      </div>

      <!-- ①-2 导航菜单区：el-menu 开启 router 模式，
           各项 index 与 /home/... 子路由一一对应，点击即跳转 -->
      <el-scrollbar class="menu-scroll">
        <el-menu
          :default-active="activeMenu"
          :collapse="collapsed"
          :collapse-transition="false"
          router
          class="layout-menu"
        >
          <el-menu-item index="/home/workbench">
            <el-icon><DataBoard /></el-icon>
            <template #title>工作台</template>
          </el-menu-item>

          <!-- 地图查看：高德地图展示有坐标车辆的实时位置 -->
          <el-menu-item index="/home/map">
            <el-icon><MapLocation /></el-icon>
            <template #title>地图查看</template>
          </el-menu-item>

          <!-- AI 助手：自然语言查车（只读，不修改数据） -->
          <el-menu-item index="/home/ai/chat">
            <el-icon><MagicStick /></el-icon>
            <template #title>AI 助手</template>
          </el-menu-item>

          <el-sub-menu index="bike">
            <template #title>
              <el-icon><Van /></el-icon>
              <span>车辆管理</span>
            </template>
            <el-menu-item index="/home/bike/list">车辆列表</el-menu-item>
            <el-menu-item index="/home/bike/type">车辆类型</el-menu-item>
            <el-menu-item index="/home/bike/repair">维修保养</el-menu-item>
          </el-sub-menu>

          <el-sub-menu index="rent">
            <template #title>
              <el-icon><Timer /></el-icon>
              <span>租借记录</span>
            </template>
            <el-menu-item index="/home/rent/list">租借记录</el-menu-item>
            <el-menu-item index="/home/rent/return">归还管理</el-menu-item>
          </el-sub-menu>

          <el-sub-menu index="user-mgmt">
            <template #title>
              <el-icon><User /></el-icon>
              <span>用户管理</span>
            </template>
            <el-menu-item index="/home/user/member">会员管理</el-menu-item>
            <el-menu-item index="/home/user/system">系统用户</el-menu-item>
          </el-sub-menu>

          <el-menu-item index="/home/statistics">
            <el-icon><DataAnalysis /></el-icon>
            <template #title>统计报表</template>
          </el-menu-item>

          <el-menu-item index="/home/settings">
            <el-icon><Setting /></el-icon>
            <template #title>系统设置</template>
          </el-menu-item>
        </el-menu>
      </el-scrollbar>
    </el-aside>

    <!-- ============ ② 右侧主区（顶栏 + 内容区，纵向排布） ============ -->
    <el-container class="layout-right">
      <!-- ②-1 顶栏：左侧(折叠钮+面包屑) / 右侧(帮助+通知+用户下拉) -->
      <el-header class="layout-header">
        <div class="header-left">
          <el-icon class="collapse-btn" @click="collapsed = !collapsed">
            <Expand v-if="collapsed" />
            <Fold v-else />
          </el-icon>
          <el-breadcrumb separator="/">
            <el-breadcrumb-item :to="{ path: '/home/workbench' }">首页</el-breadcrumb-item>
            <el-breadcrumb-item>{{ currentModule }}</el-breadcrumb-item>
          </el-breadcrumb>
        </div>

        <div class="header-right">
          <el-tooltip content="帮助文档" placement="bottom">
            <el-icon class="header-icon"><QuestionFilled /></el-icon>
          </el-tooltip>
          <el-badge :value="3" :max="99" class="notify-badge">
            <el-icon class="header-icon"><Bell /></el-icon>
          </el-badge>
          <el-dropdown trigger="click" @command="handleUserCommand">
            <div class="user-area">
              <el-avatar :size="32" class="user-avatar">
                {{ (userName || 'U').charAt(0).toUpperCase() }}
              </el-avatar>
              <span class="user-name">{{ userName }}</span>
              <el-icon class="user-arrow"><ArrowDown /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile">
                  <el-icon><User /></el-icon>个人中心
                </el-dropdown-item>
                <el-dropdown-item command="logout" divided>
                  <el-icon><SwitchButton /></el-icon>退出登录
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>

      <!-- ②-2 内容区：router-view 渲染当前子页面，带淡入滑动切换动画 -->
      <el-main class="layout-main">
        <router-view v-slot="{ Component }">
          <transition name="fade-slide" mode="out-in">
            <component :is="Component" />
          </transition>
        </router-view>
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup>
/* ==================== 脚本区说明 ====================
   ① 折叠状态 collapsed：控制侧栏宽窄
   ② 派生数据 userName / activeMenu / currentModule
   ③ 用户下拉事件 handleUserCommand：个人中心 / 退出登录
   ================================================== */
import { ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  DataBoard, MapLocation, Van, Timer, User, DataAnalysis, Setting,
  Expand, Fold, QuestionFilled, Bell, ArrowDown, SwitchButton, MagicStick
} from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'

const route = useRoute()
const router = useRouter()

/* ---------- 侧栏折叠 ---------- */
const collapsed = ref(false)

/* ---------- 用户信息（登录后存于 localStorage，键名与 Login.vue 一致） ---------- */
const userName = computed(() => {
  const raw = localStorage.getItem('user')
  if (!raw) return '未登录'
  try {
    return JSON.parse(raw).username || '未登录'
  } catch {
    return '未登录'
  }
})

/* ---------- 面包屑（根据当前路由路径取菜单名，无匹配显示"工作台"） ---------- */
const menuTitleMap = {
  '/home/workbench': '工作台',
  '/home/map': '地图查看',
  '/home/ai/chat': 'AI 助手',
  '/home/bike/list': '车辆列表',
  '/home/bike/type': '车辆类型',
  '/home/bike/repair': '维修保养',
  '/home/rent/list': '租借记录',
  '/home/rent/return': '归还管理',
  '/home/user/member': '会员管理',
  '/home/user/system': '系统用户',
  '/home/statistics': '统计报表',
  '/home/settings': '系统设置'
}

const activeMenu = computed(() => {
  return route.path.startsWith('/home/bike')
    ? route.path
    : route.path.startsWith('/home/rent')
      ? route.path
      : route.path.startsWith('/home/user')
        ? route.path
        : route.path
})

const currentModule = computed(() => menuTitleMap[route.path] || '工作台')

/* ---------- 用户下拉菜单 ---------- */
const handleUserCommand = (command) => {
  if (command === 'logout') {
    ElMessageBox.confirm('确定要退出登录吗？', '提示', {
      confirmButtonText: '退出',
      cancelButtonText: '取消',
      type: 'warning'
    })
      .then(() => {
        localStorage.removeItem('user')
        ElMessage.success('已退出登录')
        router.push('/login')
      })
      .catch(() => {})
  } else if (command === 'profile') {
    ElMessage.info('个人中心建设中，敬请期待')
  }
}


</script>

<style scoped>
/* ============ 样式区说明（自上而下对应模板结构） ============
   ① 整体布局骨架  ② 侧边栏(深蓝+白字菜单)
   ③ 右侧主区/顶栏  ④ 内容区  ⑤ 路由切换动画
   ================================================== */

/* ---------- ① 整体布局骨架 ---------- */
.app-layout {
  width: 100vw;
  height: 100vh;
}

/* ---------- ② 侧边栏（深蓝底 #001529） ---------- */
.layout-aside {
  height: 100vh;
  background: #001529;
  transition: width 0.3s ease;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.aside-top {
  height: 60px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  background: #001a3c;
}

.logo-box {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.logo-icon {
  font-size: 26px;
  line-height: 1;
}

.logo-text {
  font-size: 13px;
  font-weight: 600;
  color: #fff;
  letter-spacing: 0;
  line-height: 1.3;
  white-space: nowrap;
}

.menu-scroll {
  flex: 1;
}

.layout-menu {
  border-right: none;
  /* 背景置透明：让侧栏深蓝 #001529 整体透出 */
  background: transparent;
  /* ===== 侧栏深色主题：覆盖 Element Plus 菜单 CSS 变量 =====
     --el-menu-text-color:       菜单文字(默认深灰) → 近白色
     --el-menu-hover-text-color: 悬停时文字 → 纯白
     --el-menu-active-color:     选中项文字 → 纯白
     --el-menu-bg-color:         菜单底色(默认白) → 透明，防止展开子菜单出现白底
     --el-menu-hover-bg-color:   悬停背景 → 半透明白
     --el-menu-border-color:     菜单边框 → 透明
     以上变量会沿 DOM 向下继承，嵌套展开的子菜单同样生效 */
  --el-menu-text-color: rgba(255, 255, 255, 0.78);
  --el-menu-hover-text-color: #ffffff;
  --el-menu-active-color: #ffffff;
  --el-menu-bg-color: transparent;
  --el-menu-hover-bg-color: rgba(255, 255, 255, 0.12);
  --el-menu-border-color: transparent;
}

/* 侧栏内图标颜色跟随文字（随菜单状态白/亮变化） */
.layout-menu :deep(.el-icon) {
  color: inherit;
}

/* 展开状态：菜单撑满侧栏宽度 */
.layout-menu:not(.el-menu--collapse) {
  width: 100%;
}

/* 当前所在模块：淡蓝底色 + 左侧亮蓝指示条 */
.layout-menu :deep(.el-menu-item.is-active) {
  background-color: rgba(64, 158, 255, 0.25);
  box-shadow: inset 3px 0 0 #409eff;
}

/* ---------- 右侧 ---------- */
.layout-right {
  height: 100vh;
  overflow: hidden;
  background: #f5f7fa;
}

/* ---------- 顶栏 ---------- */
.layout-header {
  height: 60px;
  background: #fff;
  border-bottom: 1px solid #e8eaee;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 16px;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 16px;
}

.collapse-btn {
  font-size: 20px;
  cursor: pointer;
  color: #606266;
  transition: color 0.2s;
}

.collapse-btn:hover {
  color: #409eff;
}

/* ---------- 右侧操作区 ---------- */
.header-right {
  display: flex;
  align-items: center;
  gap: 18px;
}

.header-icon {
  font-size: 18px;
  color: #606266;
  cursor: pointer;
  transition: color 0.2s;
}

.header-icon:hover {
  color: #409eff;
}

.notify-badge :deep(.el-badge__content) {
  transform: translateY(-8px);
}

.user-area {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  outline: none;
}

.user-avatar {
  background: #409eff;
  color: #fff;
  font-size: 15px;
}

.user-name {
  font-size: 14px;
  color: #303133;
}

.user-arrow {
  font-size: 12px;
  color: #909399;
}

/* ---------- 内容区 ---------- */
.layout-main {
  height: calc(100vh - 60px);
  padding: 16px;
  overflow: auto;
  background: #f5f7fa;
}

/* ---------- 路由切换动画 ---------- */
.fade-slide-enter-active,
.fade-slide-leave-active {
  transition: opacity 0.25s ease, transform 0.25s ease;
}

.fade-slide-enter-from {
  opacity: 0;
  transform: translateX(16px);
}

.fade-slide-leave-to {
  opacity: 0;
  transform: translateX(-8px);
}

/* 侧栏文字淡入淡出（折叠时隐藏文字） */
.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.2s;
}

.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}
</style>
