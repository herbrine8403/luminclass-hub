<script setup>
import { computed, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { state, logout } from './store'

const route = useRoute()
const router = useRouter()

const navs = [
  { to: '/', label: '今日', group: '课堂' },
  { to: '/search', label: '搜索', group: '课堂' },
  { to: '/classes', label: '班级', group: '课堂' },
  { to: '/reports', label: '报告', group: '教学' },
  { to: '/assignments', label: '作业', group: '教学' },
  { to: '/ask', label: '问一问', group: '教学' },
  { to: '/settings', label: '设置', group: '系统' }
]

const isPublic = computed(() => route.meta.public)
const active = (to) => (to === '/' ? route.path === '/' : route.path.startsWith(to))

function onUnauthorized() {
  if (!isPublic.value) router.push({ path: '/login', query: { next: route.fullPath } })
}

onMounted(() => window.addEventListener('lc:unauthorized', onUnauthorized))
onUnmounted(() => window.removeEventListener('lc:unauthorized', onUnauthorized))

async function doLogout() {
  await logout()
  router.push('/login')
}
</script>

<template>
  <router-view v-if="isPublic" />

  <div v-else class="shell">
    <aside class="side">
      <div class="brand">
        <div class="brand-mark">L</div>
        <div>
          <div class="brand-name">LuminClass</div>
          <div class="brand-sub">课堂工作台</div>
        </div>
      </div>

      <template v-for="(group, gi) in ['课堂', '教学', '系统']" :key="group">
        <div class="nav-group">{{ group }}</div>
        <router-link
          v-for="n in navs.filter((x) => x.group === group)"
          :key="n.to"
          :to="n.to"
          class="nav-item"
          :class="{ active: active(n.to) }"
        >
          {{ n.label }}
        </router-link>
      </template>

      <div class="grow" />
      <button class="nav-item btn-ghost" style="text-align: left" @click="doLogout">退出登录</button>
    </aside>

    <main class="main">
      <div class="wrap">
        <div
          v-if="state.me?.mustChangePassword"
          class="card card-pad mb-16"
          style="border-color: #eee0c4; background: var(--amber-soft)"
        >
          <div class="flex between wrap-gap">
            <span class="small" style="color: var(--amber); line-height: 1.5">
              你还在用首次启动生成的随机密码，任何看到控制台日志的人都能登进来。
            </span>
            <router-link to="/settings" class="btn btn-sm">去改密码</router-link>
          </div>
        </div>

        <router-view />
      </div>
    </main>

    <nav class="tabbar">
      <router-link to="/" class="tab" :class="{ active: route.path === '/' }">
        <svg class="tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
          <circle cx="12" cy="12" r="7.2" />
        </svg>
        今日
      </router-link>
      <router-link to="/search" class="tab" :class="{ active: active('/search') }">
        <svg class="tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round">
          <circle cx="11" cy="11" r="6.2" />
          <path d="M15.8 15.8 20 20" />
        </svg>
        搜索
      </router-link>
      <router-link to="/classes" class="tab" :class="{ active: active('/classes') }">
        <svg class="tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7">
          <rect x="3.5" y="5" width="17" height="14" rx="2.5" />
          <path d="M3.5 9.8h17" />
        </svg>
        班级
      </router-link>
      <router-link to="/settings" class="tab" :class="{ active: active('/settings') }">
        <svg class="tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round">
          <path d="M4 8h16M4 16h16" />
          <circle cx="9" cy="8" r="2.2" fill="var(--bg)" />
          <circle cx="15" cy="16" r="2.2" fill="var(--bg)" />
        </svg>
        设置
      </router-link>
    </nav>
  </div>

  <div v-if="state.toast" class="toast" :class="state.toast.kind">{{ state.toast.message }}</div>
</template>
