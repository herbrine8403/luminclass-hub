<script setup>
import { onMounted, ref } from 'vue'
import { api } from '../api'
import { toast } from '../store'

const s = ref(null)
const loading = ref(true)
const saving = ref(false)
const testing = ref(false)
const probe = ref(null)

const form = ref({ key: '', baseUrl: '', model: '', finalLimit: 5, askLimit: 50 })
const pwd = ref({ old: '', next: '' })
const devices = ref([])
const shares = ref([])
const paired = ref(null)
const maint = ref(null)
const exporting = ref(false)
const exportResult = ref(null)

async function load() {
  loading.value = true
  try {
    s.value = await api.settings()
    form.value = {
      key: '',
      baseUrl: s.value.deepseekBaseUrl,
      model: s.value.deepseekModel,
      finalLimit: s.value.finalDailyLimit,
      askLimit: s.value.askDailyLimit
    }
    devices.value = await api.devices()
    shares.value = await api.shares()
    maint.value = await api.maintenance()
  } catch (e) {
    toast(e.message || '读取设置失败', 'error')
  } finally {
    loading.value = false
  }
}

async function save() {
  saving.value = true
  try {
    const patch = {
      deepseekBaseUrl: form.value.baseUrl,
      deepseekModel: form.value.model,
      finalDailyLimit: Number(form.value.finalLimit),
      askDailyLimit: Number(form.value.askLimit)
    }
    if (form.value.key) patch.deepseekApiKey = form.value.key
    s.value = await api.saveSettings(patch)
    form.value.key = ''
    toast('已保存，不用重启')
  } catch (e) {
    toast(e.message || '保存失败', 'error')
  } finally {
    saving.value = false
  }
}

async function clearKey() {
  if (!confirm('清空 API Key？之后终稿会退化为本地拼接。')) return
  s.value = await api.saveSettings({ deepseekApiKey: '' })
  toast('已清空')
}

async function test() {
  testing.value = true
  probe.value = null
  try {
    probe.value = await api.testLlm()
  } catch (e) {
    probe.value = { ok: false, message: e.message }
  } finally {
    testing.value = false
  }
}

async function changePwd() {
  if (pwd.value.next.length < 6) return toast('新密码至少 6 位', 'error')
  try {
    await api.changePassword(pwd.value.old, pwd.value.next)
    pwd.value = { old: '', next: '' }
    toast('密码已更新')
  } catch (e) {
    toast(e.message || '修改失败', 'error')
  }
}

async function pair() {
  const name = prompt('给这台采集设备起个名字', '教室电脑')
  if (!name) return
  paired.value = await api.pair(name, navigator.platform || '')
  devices.value = await api.devices()
}

async function revoke(d) {
  if (!confirm(`吊销「${d.name}」？这台设备会立刻无法上报。`)) return
  await api.revokeDevice(d.id)
  devices.value = await api.devices()
}

async function exportNow() {
  exporting.value = true
  try {
    exportResult.value = await api.exportZip()
    toast('导出完成')
  } catch (e) {
    toast(e.message || '导出失败', 'error')
  } finally {
    exporting.value = false
  }
}

async function backupNow() {
  try {
    const r = await api.backup()
    toast(r.message || '已备份')
    maint.value = await api.maintenance()
  } catch (e) {
    toast(e.message || '备份失败', 'error')
  }
}

function copy(text) {
  navigator.clipboard?.writeText(text)
  toast('已复制')
}

function localTime(iso) {
  if (!iso) return '从未'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}

async function revokeShare(sr) {
  if (!confirm(`撤销「${sr.title}」的分享链接？对方立刻打不开。`)) return
  await api.deleteShare(sr.id)
  shares.value = await api.shares()
}

function shareUrl(sr) {
  return `${location.origin}/s/${sr.token}`
}

function copiedShare(sr) {
  const el = document.createElement('textarea')
  el.value = shareUrl(sr)
  document.body.appendChild(el)
  el.select()
  document.execCommand('copy')
  el.remove()
  toast('链接已复制')
}

function kb(n) {
  return n > 1024 ? (n / 1024).toFixed(1) + ' MB' : n + ' KB'
}

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">设置</h1>
        <p class="page-sub">改完直接生效，不用重启服务</p>
      </div>
    </div>

    <div v-if="loading" class="card card-pad muted small">加载中…</div>

    <template v-else-if="s">
      <section class="card card-pad mb-16">
        <div class="flex between mb-16">
          <strong>模型</strong>
          <span class="pill" :class="s.deepseekKeySet ? 'pill-accent' : ''">
            {{ s.deepseekKeySet ? `已配置 ${s.deepseekKeyHint}` : '未配置（本地模式）' }}
          </span>
        </div>

        <div class="field">
          <label>DeepSeek API Key</label>
          <input v-model="form.key" class="input" type="password" :placeholder="s.deepseekKeySet ? '留空表示不修改' : 'sk-...'" />
          <span class="hint">服务端保存，客户端和浏览器都拿不到明文。留空不会覆盖已保存的 Key。</span>
        </div>

        <div class="flex wrap-gap" style="gap: 12px">
          <div class="field grow" style="min-width: 200px">
            <label>Base URL</label>
            <input v-model="form.baseUrl" class="input" />
          </div>
          <div class="field grow" style="min-width: 160px">
            <label>模型名</label>
            <input v-model="form.model" class="input" />
          </div>
        </div>

        <div class="flex wrap-gap" style="gap: 12px">
          <div class="field grow" style="min-width: 140px">
            <label>终稿每天上限（0 = 只用本地拼接）</label>
            <input v-model="form.finalLimit" class="input" type="number" min="0" />
          </div>
          <div class="field grow" style="min-width: 140px">
            <label>提问每天上限</label>
            <input v-model="form.askLimit" class="input" type="number" min="0" />
          </div>
        </div>

        <div class="flex wrap-gap">
          <button class="btn btn-primary" :disabled="saving" @click="save">{{ saving ? '保存中…' : '保存' }}</button>
          <button class="btn" :disabled="testing" @click="test">{{ testing ? '测试中…' : '测试连接' }}</button>
          <button v-if="s.deepseekKeySet" class="btn btn-danger" @click="clearKey">清空 Key</button>
        </div>

        <div v-if="probe" class="mt-16 small" :style="{ color: probe.ok ? 'var(--accent-ink)' : 'var(--danger)' }">
          {{ probe.ok ? '✓ 连通' : '✗ 失败' }} · {{ probe.model }} · {{ probe.latencyMs }} ms · {{ probe.message }}
        </div>

        <p class="hint mt-16">
          今天已用：终稿 {{ s.finalUsed }} 次、提问 {{ s.askUsed }} 次。配置文件 {{ s.file }}
        </p>
      </section>

      <section class="card card-pad mb-16">
        <strong>安全</strong>
        <p class="hint mt-8 mb-16">只有一个管理员账号。密码换掉之后，其他浏览器上的会话仍然有效，直到 7 天过期。</p>
        <div class="flex wrap-gap" style="gap: 12px">
          <div class="field grow" style="min-width: 160px">
            <label>当前密码</label>
            <input v-model="pwd.old" class="input" type="password" autocomplete="current-password" />
          </div>
          <div class="field grow" style="min-width: 160px">
            <label>新密码（至少 6 位）</label>
            <input v-model="pwd.next" class="input" type="password" autocomplete="new-password" />
          </div>
        </div>
        <button class="btn" :disabled="!pwd.old || !pwd.next" @click="changePwd">修改密码</button>
      </section>

      <section class="card card-pad mb-16">
        <div class="flex between mb-8">
          <strong>采集设备</strong>
          <button class="btn btn-sm" @click="pair">配对新设备</button>
        </div>
        <p class="hint mb-16">设备 token 只能写入，读不到任何课堂内容。丢了就吊销重配。</p>

        <div v-if="paired" class="card card-pad mb-16" style="background: var(--accent-soft); border-color: #cfe0d7">
          <div class="small" style="color: var(--accent-ink); font-weight: 600">这个 token 只显示一次</div>
          <div class="mono small mt-8" style="word-break: break-all">{{ paired.token }}</div>
          <div class="flex mt-8" style="gap: 6px">
            <button class="btn btn-sm" @click="copy(paired.token)">复制</button>
            <span class="hint">填到客户端「服务端」设置里，或设成 LUMINCLASS_DEVICE_TOKEN</span>
          </div>
        </div>

        <div v-if="!devices.length" class="hint">还没有配对过设备。</div>
        <div v-else class="rows">
          <div v-for="d in devices" :key="d.id" class="row">
            <div class="row-main">
              <div class="row-title">
                {{ d.name }}
                <span v-if="d.revoked" class="pill">已吊销</span>
              </div>
              <div class="row-sub">{{ d.platform || '未知平台' }} · 最后在线 {{ localTime(d.lastSeenAt) }}</div>
            </div>
            <button v-if="!d.revoked" class="btn btn-sm btn-danger" @click="revoke(d)">吊销</button>
          </div>
        </div>
      </section>

      <section class="card card-pad mb-16">
        <strong>分享链接</strong>
        <p class="hint mt-8 mb-16">
          给家长看的只读页。默认只含摘要与作业，不含原始转写；链接可以随时撤销。
        </p>
        <div v-if="!shares.length" class="hint">还没有分享过。在课堂详情或报告页点「分享」生成。</div>
        <div v-else class="rows">
          <div v-for="sr in shares" :key="sr.id" class="row">
            <div class="row-main">
              <div class="row-title">
                {{ sr.title }}
                <span class="pill">{{ sr.scope === 'week' ? '周' : sr.scope === 'day' ? '日' : '课' }}</span>
                <span v-if="sr.hasPassword" class="pill">口令</span>
              </div>
              <div class="row-sub">
                {{ sr.expiresAt ? '有效至 ' + sr.expiresAt : '永久有效' }} · 打开 {{ sr.hits }} 次 ·
                {{ sr.token.slice(0, 8) }}…
              </div>
            </div>
            <div class="flex" style="gap: 6px">
              <button class="btn btn-sm" @click="copiedShare(sr)">复制</button>
              <button class="btn btn-sm btn-danger" @click="revokeShare(sr)">撤销</button>
            </div>
          </div>
        </div>
      </section>

      <section class="card card-pad mb-16">
        <strong>数据</strong>
        <p class="hint mt-8 mb-16">
          数据只在这台机器上。换手机、清数据之前先导出一份。
        </p>
        <div class="flex wrap-gap">
          <button class="btn" :disabled="exporting" @click="exportNow">{{ exporting ? '打包中…' : '导出全部记录（zip）' }}</button>
          <button class="btn" @click="backupNow">立即备份数据库</button>
        </div>
        <div v-if="exportResult" class="mt-16 small">
          已生成 {{ exportResult.lessons }} 节课，{{ kb(Math.round(exportResult.bytes / 1024)) }} ·
          <a :href="api.downloadUrl(exportResult.file.split('/').pop())" style="color: var(--accent); text-decoration: underline">下载</a>
        </div>
        <div v-if="maint" class="mt-16 hint">
          数据库 {{ kb(maint.dbKb) }} · {{ maint.lessons }} 节课 · {{ maint.segments }} 段 · 剩余空间 {{ maint.diskFreeMb }} MB
        </div>
      </section>
    </template>
  </div>
</template>
