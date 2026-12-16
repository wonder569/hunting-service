<template>
  <main class="login-page">
    <div class="login-decoration login-decoration-one" aria-hidden="true" />
    <div class="login-decoration login-decoration-two" aria-hidden="true" />

    <section class="login-card" aria-labelledby="login-title">
      <div class="login-brand">
        <span class="login-brand-mark"><Operation /></span>
        <span class="login-brand-copy">
          <strong>HUNTING</strong>
          <span>管理控制台</span>
        </span>
      </div>

      <div class="login-heading">
        <h1 id="login-title">欢迎回来</h1>
        <p>登录以继续使用 Hunting Service</p>
      </div>

      <el-alert
        v-if="expired"
        class="login-notice"
        title="登录状态已过期，请重新登录"
        type="warning"
        :closable="false"
        show-icon
      />
      <el-alert
        v-if="unavailable"
        class="login-notice"
        title="暂时无法连接认证服务，请检查服务状态后重试"
        type="error"
        :closable="false"
        show-icon
      />

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        class="login-form"
        label-position="top"
        @submit.prevent="submit"
      >
        <el-form-item label="用户名" prop="username">
          <el-input
            v-model="form.username"
            size="large"
            placeholder="请输入用户名"
            autocomplete="username"
            :prefix-icon="User"
            autofocus
          />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input
            v-model="form.password"
            size="large"
            type="password"
            placeholder="请输入密码"
            autocomplete="current-password"
            show-password
            :prefix-icon="Lock"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-button
          class="login-submit"
          type="primary"
          size="large"
          native-type="submit"
          :loading="loading"
        >
          登录
          <ArrowRight v-if="!loading" class="submit-icon" />
        </el-button>
      </el-form>

      <p class="login-footer">安全访问 · Hunting Service</p>
    </section>
  </main>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElAlert, ElButton, ElForm, ElFormItem, ElInput, ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { ArrowRight, Lock, Operation, User } from '@element-plus/icons-vue'
import { login } from '@/services/auth'

const route = useRoute()
const router = useRouter()
const formRef = ref<FormInstance>()
const loading = ref(false)
const expired = ref(false)
const unavailable = ref(false)
const form = reactive({ username: '', password: '' })
const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

onMounted(() => {
  expired.value = route.query.expired === '1'
  unavailable.value = route.query.error === 'unavailable'
})

async function submit() {
  if (!formRef.value) {
    return
  }
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) {
    return
  }

  loading.value = true
  try {
    await login(form.username.trim(), form.password)
    const redirect = route.query.redirect
    const destination = typeof redirect === 'string'
      && redirect.startsWith('/')
      && !redirect.startsWith('//')
      ? redirect
      : '/'
    await router.replace(destination)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '登录失败，请稍后重试')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  position: relative;
  display: grid;
  min-height: 100vh;
  overflow: hidden;
  place-items: center;
  padding: 32px 20px;
  background:
    radial-gradient(ellipse at 12% 9%, rgb(91 114 224 / 12%), transparent 34%),
    radial-gradient(ellipse at 91% 88%, rgb(44 174 158 / 10%), transparent 31%),
    #f4f6fb;
}

.login-decoration {
  position: absolute;
  width: 400px;
  height: 400px;
  border: 1px solid rgb(91 114 224 / 9%);
  border-radius: 50%;
  pointer-events: none;
}

.login-decoration::before,
.login-decoration::after {
  position: absolute;
  border: 1px solid rgb(91 114 224 / 7%);
  border-radius: 50%;
  content: "";
  inset: 30px;
}

.login-decoration::after {
  inset: 68px;
}

.login-decoration-one {
  top: -228px;
  left: -180px;
}

.login-decoration-two {
  right: -240px;
  bottom: -270px;
  width: 500px;
  height: 500px;
  border-color: rgb(44 174 158 / 10%);
}

.login-card {
  position: relative;
  width: min(100%, 440px);
  padding: 40px 42px 28px;
  border: 1px solid #e8ebf3;
  border-radius: 18px;
  background: rgb(255 255 255 / 96%);
  box-shadow: 0 24px 70px rgb(34 48 78 / 10%), 0 3px 10px rgb(34 48 78 / 3%);
}

.login-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 36px;
}

.login-brand-mark {
  display: grid;
  width: 42px;
  height: 42px;
  place-items: center;
  border-radius: 13px;
  color: #fff;
  background: linear-gradient(145deg, #6479ea, #4558bb);
  box-shadow: 0 7px 16px rgb(76 96 200 / 25%);
  font-size: 20px;
}

.login-brand-copy {
  display: grid;
  gap: 3px;
}

.login-brand-copy strong {
  color: #202a42;
  font-size: 14px;
  letter-spacing: 1.5px;
}

.login-brand-copy span {
  color: #8992a4;
  font-size: 11px;
}

.login-heading {
  margin-bottom: 25px;
}

.login-heading h1 {
  margin: 0 0 8px;
  color: #20283a;
  font-size: 25px;
  font-weight: 650;
  letter-spacing: -0.5px;
}

.login-heading p {
  margin: 0;
  color: #8992a4;
  font-size: 13px;
}

.login-notice {
  margin-bottom: 18px;
}

.login-form :deep(.el-form-item) {
  margin-bottom: 20px;
}

.login-form :deep(.el-form-item__label) {
  padding-bottom: 7px;
  color: #515c72;
  font-size: 12px;
  font-weight: 600;
}

.login-form :deep(.el-input__wrapper) {
  min-height: 44px;
  border-radius: 9px;
  box-shadow: 0 0 0 1px #e6e9f1 inset;
}

.login-form :deep(.el-input__wrapper:hover) {
  box-shadow: 0 0 0 1px #b6c0ed inset;
}

.login-submit {
  width: 100%;
  min-height: 46px;
  margin-top: 5px;
  border: 0;
  border-radius: 9px;
  background: linear-gradient(105deg, #566bd7, #6579e7);
  box-shadow: 0 7px 15px rgb(80 101 207 / 20%);
  font-size: 14px;
  font-weight: 600;
  letter-spacing: 1px;
}

.login-submit:hover {
  background: linear-gradient(105deg, #4c61ca, #596edc);
}

.submit-icon {
  width: 16px;
  height: 16px;
  margin-left: 9px;
}

.login-footer {
  padding-top: 21px;
  margin: 0;
  color: #a4abba;
  font-size: 11px;
  text-align: center;
}

@media (max-width: 480px) {
  .login-card {
    padding: 32px 24px 23px;
  }
}
</style>
