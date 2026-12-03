<script setup>
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { login } from '../store'
import { ApiError } from '../api'

const router = useRouter()
const route = useRoute()
const password = ref('')
const busy = ref(false)
const error = ref('')
const hint = ref('')

async function submit() {
  if (!password.value) return
  busy.value = true
  error.value = ''
  hint.value = ''
  try {
    await login(password.value)
    router.replace(route.query.next || '/')
  } catch (e) {
    error.value = e instanceof ApiError ? e.message : '登录失败'
    hint.value = e instanceof ApiError ? e.hint || '' : ''
    password.value = ''
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="login-shell">
    <form class="login-card" @submit.prevent="submit">
      <div class="brand" style="padding: 0 0 16px">
        <div class="brand-mark">L</div>
        <div>
          <div class="brand-name">LuminClass</div>
          <div class="brand-sub">课堂工作台</div>
        </div>
      </div>

      <h1 class="login-title">登录</h1>
      <p class="login-sub">只有管理员一个账号。密码在服务端首次启动时打印在日志里。</p>

      <div class="field">
        <label for="pw">管理员密码</label>
        <input
          id="pw"
          v-model="password"
          class="input"
          type="password"
          autocomplete="current-password"
          autofocus
          placeholder="••••••••"
        />
      </div>

      <p v-if="error" class="small" style="color: var(--danger); margin-bottom: 12px">
        {{ error }}
        <span v-if="hint" class="faint" style="display: block; margin-top: 3px">{{ hint }}</span>
      </p>

      <button class="btn btn-primary" style="width: 100%; justify-content: center" :disabled="busy || !password">
        {{ busy ? '登录中…' : '进入' }}
      </button>

      <p class="hint mt-16">
        忘记密码：停掉服务，删掉数据库里的 <code>admin_password_hash</code>，重启会重新生成一个并打印出来。
      </p>
    </form>
  </div>
</template>
