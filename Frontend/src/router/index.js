import { createRouter, createWebHistory } from 'vue-router'
import Register from '../views/Register.vue'
import Login from '../views/Login.vue'
import Home from '../views/Home.vue'
import Workbench from '../views/home/Workbench.vue'
import BikeMap from '../views/home/BikeMap.vue'
import BikeList from '../views/home/BikeList.vue'
import BikeType from '../views/home/BikeType.vue'
import BikeRepair from '../views/home/BikeRepair.vue'
import UserMember from '../views/home/UserMember.vue'
import UserSystem from '../views/home/UserSystem.vue'
import Settings from '../views/home/Settings.vue'
import RentList from '../views/home/RentList.vue'
import RentReturn from '../views/home/RentReturn.vue'
import Statistics from '../views/home/Statistics.vue'
import AiChat from '../views/home/AiChat.vue'

const router = createRouter({
  history: createWebHistory(),

  routes: [
    // 根路径：已登录进主界面，未登录去登录页
    {
      path: '/',
      redirect: () => (localStorage.getItem('user') ? '/home/workbench' : '/login')
    },

    // 注册
    {
      path: '/register',
      name: 'Register',
      component: Register
    },

    // 登录
    {
      path: '/login',
      name: 'Login',
      component: Login
    },

    // 登录后的主界面框架（侧栏 + 顶栏 + 内容区）
    {
      path: '/home',
      component: Home,
      redirect: '/home/workbench',
      children: [
        // 工作台
        { path: 'workbench', name: 'Workbench', component: Workbench },

        // 地图查看（高德地图展示有坐标的车辆实时位置）
        { path: 'map', name: 'BikeMap', component: BikeMap },

        // AI 助手（自然语言查车，只读）
        { path: 'ai/chat', name: 'AiChat', component: AiChat },

        // 车辆管理
        { path: 'bike/list', name: 'BikeList', component: BikeList },
        { path: 'bike/type', name: 'BikeType', component: BikeType },
        { path: 'bike/repair', name: 'BikeRepair', component: BikeRepair },

        // 租借记录
        { path: 'rent/list', name: 'RentList', component: RentList },
        { path: 'rent/return', name: 'RentReturn', component: RentReturn },

        // 用户管理
        { path: 'user/member', name: 'UserMember', component: UserMember },
        { path: 'user/system', name: 'UserSystem', component: UserSystem },

        // 统计报表 / 系统设置
        { path: 'statistics', name: 'Statistics', component: Statistics },
        { path: 'settings', name: 'Settings', component: Settings }
      ]
    }
  ]
})

// 登录守卫：访问受保护页面（/home 下所有）时，未登录一律弹回登录页
router.beforeEach((to) => {
  const loggedIn = !!localStorage.getItem('user')

  if (to.path.startsWith('/home') && !loggedIn) {
    return { path: '/login' }
  }

  // 已登录用户访问登录/注册页时，直接进入主界面
  if ((to.path === '/login' || to.path === '/register') && loggedIn) {
    return { path: '/home/workbench' }
  }
})

/* ===================================================================
 * ★ 每次路由跳转都刷新整页 ★
 * -------------------------------------------------------------------
 *   用模块级变量 isInitialNavigation 标记“本次页面加载后的第一次导航”，
 * =================================================================== */
// 模块加载时（页面启动）为 true，表示尚未发生过任何导航
let isInitialNavigation = true

// afterEach：每次导航【成功完成后】触发（跳转已发生、新页面渲染前）
router.afterEach(() => {
  // ① 页面打开或手动刷新后的第一次导航：直接放行，不做整页刷新，
  if (isInitialNavigation) {
    isInitialNavigation = false // 消费标记：之后的导航才算是“真正的跳转”
    return
  }

  // ② 从第二次导航起：每次跳转都整页刷新。
  //    页面重载后 isInitialNavigation 会随脚本重启复位为 true，
  //    因此刷新后的初始导航会走 ① 放行，不会再次触发刷新，天然避免死循环。
  location.reload() // 整页重载；如需强制绕过浏览器缓存可改 location.reload(true)
})

export default router
