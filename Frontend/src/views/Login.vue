<template>
  <div class="login-container">
    <div class="login-box">
      <h1>电动自行车物联网监控系统</h1>
      <h2>用户登录</h2>

      <form @submit.prevent="handleLogin">
        <div class="form-item">
          <label>用户名</label>
          <input
              v-model="form.username"
              type="text"
              placeholder="请输入用户名"
          />
        </div>

        <div class="form-item">
          <label>密码</label>
          <input
              v-model="form.password"
              type="password"
              placeholder="请输入密码"
          />
        </div>



        <button type="submit">登录</button>

        <p class="login-link">
          没有账号？
          <router-link to="/register">去注册</router-link>
        </p>
      </form>
    </div>
    <!-- 自定义弹窗：成功与失败提示都通过弹窗展示 -->
    <MessageModal
        v-model:visible="modal.visible"
        :message="modal.message"
        :type="modal.type"
        @update:visible="onModalClose"
    />
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { login } from '../api/user.js'
import MessageModal from '../components/MessageModal.vue'

const router = useRouter()

const form = ref({
  username: '',
  password: '',
})


// 弹窗数据
const modal = ref({
  visible: false,
  message: '',
  type: 'info' // success / error / info
})

// 登录成功后是否待跳转
const shouldRedirect = ref(false)

// 打开弹窗的辅助函数
const openModal = (message, type = 'info') => {
  modal.value.message = message
  modal.value.type = type
  modal.value.visible = true
}
// 登录
const handleLogin = async () => {

  // 1. 判断用户名
  if (!form.value.username) {
    openModal('请输入用户名', 'error')
    return
  }

  // 2. 判断密码
  if (!form.value.password) {
    openModal('请输入密码', 'error')
    return
  }

  try {

    // 调用后端注册接口
    //async函数与await配对
    const response = await login({
      username: form.value.username,
      password: form.value.password
    })

    console.log('后端返回的数据：', response.data)
    console.log('JSON数据：', JSON.stringify(form.value))

    // 登录成功 - 保存用户信息（跳转在弹窗关闭后进行）
    if (response.data && response.data.id) {
      localStorage.setItem('user', JSON.stringify(response.data))
      shouldRedirect.value = true
    }

    // 先展示成功提示
    openModal(response.data.message || '登录成功', 'success')

  } catch (error) {

    console.error('登录失败：', error)

    if (error.response) {
      // 后端返回的错误信息 - 弹窗展示
      openModal(error.response.data.message || '登录失败', 'error')
    } else {
      // 无法连接服务器 - 以额外弹窗形式展示
      openModal('无法连接服务器，请检查后端是否启动', 'error')
    }
  }
}

// 弹窗关闭时：登录成功则进入主界面
const onModalClose = () => {
  if (shouldRedirect.value) {
    shouldRedirect.value = false
    router.push('/home/workbench')
  }
}
</script>

<style scoped>
.login-container {
  min-height: 100vh;
  display: flex;
  justify-content: center;
  align-items: center;
  background: #f5f7fa;
}

.login-box {
  width: 400px;
  padding: 40px;
  background: white;
  border-radius: 10px;
  box-shadow: 0 4px 20px rgba(0, 0, 0, 0.1);
}

h1 {
  text-align: center;
  margin-bottom: 10px;
  font-size: 26px;
}

h2 {
  text-align: center;
  margin-bottom: 30px;
  font-weight: normal;
}

.form-item {
  margin-bottom: 20px;
}

.form-item label {
  display: block;
  margin-bottom: 8px;
}

.form-item input {
  width: 100%;
  padding: 10px;
  box-sizing: border-box;
  border: 1px solid #ddd;
  border-radius: 5px;
}

button {
  width: 100%;
  padding: 12px;
  border: none;
  border-radius: 5px;
  background: #409eff;
  color: white;
  cursor: pointer;
}

.login-link {
  text-align: center;
  margin-top: 20px;
}
</style>

