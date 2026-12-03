import { reactive } from 'vue'
import { api } from './api'

export const state = reactive({
  me: null,
  ready: false,
  classes: [],
  toast: null
})

let toastTimer = null

export function toast(message, kind = 'info') {
  state.toast = { message, kind, id: Date.now() }
  clearTimeout(toastTimer)
  toastTimer = setTimeout(() => (state.toast = null), 3200)
}

export async function refreshMe() {
  const me = await api.me()
  state.me = me
  state.ready = true
  return me
}

export async function login(password) {
  const res = await api.login(password)
  await refreshMe()
  return res
}

export async function logout() {
  await api.logout().catch(() => {})
  state.me = null
  state.classes = []
}

export async function loadClasses(force = false) {
  if (!force && state.classes.length) return state.classes
  state.classes = await api.classes()
  return state.classes
}

export function fmtDuration(ms) {
  if (!ms) return '—'
  const m = Math.round(ms / 60000)
  if (m < 60) return `${m} 分钟`
  return `${Math.floor(m / 60)} 小时 ${m % 60} 分`
}

export function mmss(ms) {
  const s = Math.max(0, Math.floor(ms / 1000))
  return `${String(Math.floor(s / 60)).padStart(2, '0')}:${String(s % 60).padStart(2, '0')}`
}

export function hhmm(iso) {
  if (!iso) return ''
  const m = iso.match(/T(\d{2}):(\d{2})/)
  return m ? `${m[1]}:${m[2]}` : ''
}

export function today() {
  const d = new Date()
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

export function weekday(dateStr) {
  const d = new Date(dateStr + 'T00:00:00')
  return '日一二三四五六'[d.getDay()]
}
