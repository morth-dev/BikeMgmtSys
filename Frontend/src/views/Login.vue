<template>
  <div class="login-container">
    <div class="login-box">
      <h1>自行车管理系统</h1>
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
  </div>
</template>

<script setup>
import { ref } from 'vue'

const form = ref({
  username: '',
  password: '',
})

const handleLogin = () => {
  console.log('登录数据：', form.value)
  console.log('JSON数据：', JSON.stringify(form.value))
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

