<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { api } from '../api'
import ShareDialog from '../components/ShareDialog.vue'
import { loadClasses, state, toast, today } from '../store'

const classId = ref('')
const scope = ref('day')
const shareOpen = ref(false)
const date = ref(today())
const digest = ref(null)
const loading = ref(false)
const job = ref(null)
const error = ref('')
const list = ref([])

const monday = computed(() => {
  const d = new Date(date.value + 'T00:00:00')
  const shift = (d.getDay() + 6) % 7
  d.setDate(d.getDate() - shift)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
})

const sunday = computed(() => {
  const d = new Date(monday.value + 'T00:00:00')
  d.setDate(d.getDate() + 6)
  const p = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
})

const periodKey = computed(() => (scope.value === 'week' ? monday.value : date.value))

function classNameOf(id) {
  return state.classes.find((c) => c.id === id)?.name || id
}
const canRun = computed(() => classId.value && date.value && !job.value)

async function loadDigest() {
  digest.value = null
  error.value = ''
  if (!classId.value) return
  loading.value = true
  try {
    digest.value = await api.digests.get(classId.value, periodKey.value, scope.value)
  } catch (e) {
    if (e.code !== 'not_found') error.value = e.message || ''
  } finally {
    loading.value = false
  }
}

async function loadList() {
  try {
    list.value = await api.digests.all(scope.value)
  } catch {}
}

async function generate() {
  error.value = ''
  try {
    const { jobId } = await api.makeDigest({ classId: classId.value, date: periodKey.value, scope: scope.value })
    job.value = { id: jobId, state: 'queued', progress: 0, message: '排队中' }
    poll(jobId)
  } catch (e) {
    error.value = e.message || '提交失败'
  }
}

function poll(id) {
  const timer = setInterval(async () => {
    try {
      const j = await api.jobs(id)
      job.value = j
      if (j.state === 'done') {
        clearInterval(timer)
        job.value = null
        await loadDigest()
        await loadList()
        toast('报告已生成')
      } else if (j.state === 'failed') {
        clearInterval(timer)
        job.value = null
        error.value = j.error || '生成失败'
      }
    } catch {
      clearInterval(timer)
      job.value = null
    }
  }, 700)
}

async function copy() {
  await navigator.clipboard?.writeText(digest.value.text)
  toast('已复制')
}

function download() {
  const blob = new Blob([digest.value.text], { type: 'text/markdown;charset=utf-8' })
  const a = document.createElement('a')
  a.href = URL.createObjectURL(blob)
  a.download = `${classId.value}-${periodKey.value}-${scope.value}.md`
  a.click()
  URL.revokeObjectURL(a.href)
}

watch([classId, date, scope], async () => {
  await loadDigest()
  await loadList()
})

onMounted(async () => {
  await loadClasses()
  if (state.classes.length) classId.value = state.classes[0].id
})

function fmt(line) {
  if (line.startsWith('# ')) return 'font-weight:650;margin:20px 0 6px;font-size:17px;color:var(--ink)'
  if (line.startsWith('## ')) return 'font-weight:650;margin:18px 0 5px;font-size:15px;color:var(--ink)'
  if (line.startsWith('### ')) return 'font-weight:600;margin:14px 0 4px;font-size:13.5px;color:var(--muted)'
  if (line.startsWith('- ')) return 'padding-left:15px;text-indent:-15px;margin:3px 0'
  if (!line.trim()) return 'height:6px'
  return 'margin:4px 0'
}
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">报告</h1>
        <p class="page-sub">
          {{ scope === 'week' ? `${monday} 至 ${sunday}` : date }} ·
          一天的课压成一页纸，家长会前十分钟能看完
        </p>
      </div>
    </div>

    <div class="flex mb-16 wrap-gap">
      <div class="flex" style="gap: 2px; background: var(--surface-2); padding: 2px; border-radius: 8px; border: 1px solid var(--line)">
        <button
          class="btn btn-sm"
          :style="scope === 'day' ? 'background:#fff;border-color:var(--line-strong);font-weight:600' : 'border-color:transparent;background:transparent'"
          @click="scope = 'day'"
        >
          日报
        </button>
        <button
          class="btn btn-sm"
          :style="scope === 'week' ? 'background:#fff;border-color:var(--line-strong);font-weight:600' : 'border-color:transparent;background:transparent'"
          @click="scope = 'week'"
        >
          周报
        </button>
      </div>

      <select v-model="classId" class="input" style="width: auto; padding: 6px 30px 6px 10px">
        <option value="" disabled>选班级</option>
        <option v-for="c in state.classes" :key="c.id" :value="c.id">{{ c.name }}</option>
      </select>
      <input v-model="date" type="date" class="input" style="width: 140px; padding: 5px 8px" />
      <button class="btn btn-primary" :disabled="!canRun" @click="generate">
        {{ job ? '生成中…' : digest ? '重新生成' : '生成' }}
      </button>
    </div>

    <div v-if="job" class="card card-pad mb-16">
      <div class="flex between small mb-8">
        <span>{{ job.message || '排队中' }}</span>
        <span class="faint">{{ job.progress }}%</span>
      </div>
      <div style="height: 4px; background: var(--surface-2); border-radius: 2px">
        <div
          style="height: 4px; background: var(--accent); border-radius: 2px; transition: width 0.4s ease"
          :style="{ width: Math.max(4, job.progress) + '%' }"
        ></div>
      </div>
    </div>

    <div v-if="error" class="card card-pad mb-16" style="color: var(--danger)">{{ error }}</div>

    <div v-if="!classId" class="empty card">
      <div class="empty-mark">▥</div>
      <h3>先选个班级</h3>
      <p>报告按「班级 + 日期」生成。</p>
    </div>

    <div v-else-if="loading" class="card card-pad muted small">读取中…</div>

    <div v-else-if="!digest" class="empty card">
      <div class="empty-mark">▥</div>
      <h3>{{ scope === 'week' ? '这一周还没有周报' : '这一天还没有终稿' }}</h3>
      <p>点上面的生成按钮。没配模型时会把各科摘要本地拼起来——能用，只是没那么聪明。</p>
    </div>

    <article v-else class="card card-pad">
      <div class="flex between mb-16 wrap-gap">
        <span class="pill">{{ digest.model === 'local' ? '本地拼接' : digest.model }}</span>
        <div class="flex" style="gap: 6px">
          <button class="btn btn-sm" @click="shareOpen = true">分享</button>
          <button class="btn btn-sm" @click="copy">复制</button>
          <button class="btn btn-sm" @click="download">下载 .md</button>
        </div>
      </div>
      <div>
        <p v-for="(line, i) in digest.text.split('\n')" :key="i" :style="fmt(line)">
          {{ line.replace(/^#+\s*/, '') }}
        </p>
      </div>
    </article>

    <section v-if="list.length" class="mt-24">
      <h2 style="font-size: 14px; font-weight: 650; margin-bottom: 10px">最近的{{ scope === 'week' ? '周报' : '日报' }}</h2>
      <div class="rows card card-pad">
        <div
          v-for="d in list.slice(0, 8)"
          :key="d.id"
          class="row"
          style="cursor: pointer"
          @click="classId = d.classId; date = d.date; scope = d.scope"
        >
          <div class="row-main">
            <div class="row-title">{{ d.className || d.classId }} · {{ d.date }}{{ d.endDate ? ` 至 ${d.endDate}` : '' }}</div>
            <div class="row-sub">{{ d.text.replace(/^#+\s*/gm, '').replace(/\n+/g, ' ').slice(0, 60) }}</div>
          </div>
          <span class="pill">{{ d.model === 'local' ? '本地' : 'AI' }}</span>
        </div>
      </div>
    </section>
  </div>

    <ShareDialog
      :open="shareOpen"
      :scope="scope === 'week' ? 'week' : 'day'"
      :ref-id="`${classId}|${periodKey}`"
      :title="scope === 'week' ? `${classNameOf(classId)} · 一周小结` : `${classNameOf(classId)} · ${date}`"
      :allow-transcript="false"
      @close="shareOpen = false"
    />
</template>
