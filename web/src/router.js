import { createRouter, createWebHistory } from 'vue-router'
import { state, refreshMe } from './store'

import Login from './pages/Login.vue'
import Today from './pages/Today.vue'
import Lesson from './pages/Lesson.vue'
import Search from './pages/Search.vue'
import Classes from './pages/Classes.vue'
import ClassDetail from './pages/ClassDetail.vue'
import Reports from './pages/Reports.vue'
import Assignments from './pages/Assignments.vue'
import Ask from './pages/Ask.vue'
import Settings from './pages/Settings.vue'

const routes = [
  { path: '/login', component: Login, meta: { public: true } },
  { path: '/', component: Today },
  { path: '/lessons/:id', component: Lesson },
  { path: '/search', component: Search },
  { path: '/classes', component: Classes },
  { path: '/classes/:id', component: ClassDetail },
  { path: '/reports', component: Reports },
  { path: '/assignments', component: Assignments },
  { path: '/ask', component: Ask },
  { path: '/settings', component: Settings },
  { path: '/:pathMatch(.*)*', redirect: '/' }
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 })
})

router.beforeEach(async (to) => {
  if (!state.ready) {
    try {
      await refreshMe()
    } catch {
      state.me = null
      state.ready = true
    }
  }
  if (to.meta.public) {
    // 已登录还去登录页，直接回家
    if (to.path === '/login' && state.me?.admin) return { path: '/' }
    return true
  }
  if (!state.me?.admin) return { path: '/login', query: { next: to.fullPath } }
  return true
})

export default router
