import { createRouter, createWebHistory } from 'vue-router'
import Register from '../views/Register.vue'
import Login from '../views/Login.vue'

const router = createRouter({
  history: createWebHistory(),

  routes: [
    // 根路径自动跳登录页
    {
      path: '/',
      redirect: '/login'
    },
      //注册
    {
      path: '/register',
      name: 'Register',
      component: Register
    },
      //登录
    {
      path: '/login',
      name: 'Login',
      component:Login
    }
  ]

})



export default router