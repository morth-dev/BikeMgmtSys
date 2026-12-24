<template>
  <div class="register-container">
    <div class="register-box">
      <h1>电动自行车物联网监控系统</h1>
      <h2>用户注册</h2>

      <form @submit.prevent="handleRegister">
        <!-- 用户名 -->
        <div class="form-item">
          <label>用户名</label>
          <input
              v-model="form.username"
              type="text"
              placeholder="请输入用户名"
          />
        </div>

        <!-- 密码 -->
        <div class="form-item">
          <label>密码</label>
          <input
              v-model="form.password"
              type="password"
              placeholder="请输入密码"
          />
        </div>

        <!-- 确认密码 -->
        <div class="form-item">
          <label>确认密码</label>
          <input
              v-model="form.confirmPassword"
              type="password"
              placeholder="请再次输入密码"
          />
        </div>

        <!-- 注册按钮 -->
        <button type="submit">
          注册
        </button>

        <p class="login-link">
          已有账号？
          <router-link to="/login">
            去登录
          </router-link>
        </p>
      </form>
    </div>

    <!-- 自定义弹窗：成功与失败提示都通过弹窗展示 -->
    <MessageModal
        v-model:visible="modal.visible"
        :message="modal.message"
        :type="modal.type"
    />
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { register } from '../api/user.js'
import MessageModal from '../components/MessageModal.vue'

// 表单数据
const form = ref({
  username: '',
  password: '',
  confirmPassword: ''
})

// 弹窗数据
const modal = ref({
  visible: false,
  message: '',
  type: 'info' // success / error / info
})

// 打开弹窗的辅助函数
const openModal = (message, type = 'info') => {
  modal.value.message = message
  modal.value.type = type
  modal.value.visible = true
}

// 注册
const handleRegister = async () => {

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

  // 3. 判断两次密码
  if (form.value.password !== form.value.confirmPassword) {
    openModal('两次输入的密码不一致', 'error')
    return
  }

  try {

    // 调用后端注册接口
    //async函数与await配对
    const response = await register({
      username: form.value.username,
      password: form.value.password
    })

    console.log('后端返回的数据：', response.data)
    console.log('JSON数据：', JSON.stringify(form.value))
    // 获取后端 JSON
    // 注册成功 - 弹窗展示
    openModal(response.data.message || '注册成功', 'success')

  } catch (error) {

    console.error('注册失败：', error)

    if (error.response) {
      // 后端返回的错误信息 - 弹窗展示
      openModal(error.response.data.message || '注册失败', 'error')
    } else {
      // 无法连接服务器 - 以额外弹窗形式展示
      openModal('无法连接服务器，请检查后端是否启动', 'error')
    }
  }
}

</script>

<style scoped>
.register-container {
  min-height: 100vh;
  display: flex;
  justify-content: center;
  align-items: center;
  background: #f5f7fa;
}

.register-box {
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
