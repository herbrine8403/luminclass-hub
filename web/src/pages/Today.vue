<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '../api'
import { state, loadClasses, fmtDuration, hhmm, today, weekday, toast } from '../store'

const router = useRouter()
const date = ref(today())
const classId = ref('')
const items = ref([])
const cursor = ref(null)
const loading = ref(true)
const loadingMore = ref(false)
const error = ref('')

const isToday = computed(() => date.value === today())
const totalMinutes = computed(() =>
  Math.round(items.value.reduce((n, x) => n + (x.speechMs || 0), 0) / 60000)
)

function shift(days) {
  const d = new Date(date.value + 'T00:00:00')
  d.setDate(d.getDate() + days)
  const p = (n) => String(n).padStart(2, '0')
  date.value = `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`
}

const dateLabel = computed(() => {
  const m = date.value.match(/(-(\d{2})-(\d{2}))$/)
  return m ? `${Number(m[2])} 月 ${Number(m[3])} 日` : date.value
})

async function load(reset = true) {
  if (reset) {
    loading.value = true
    cursor.value = null
    items.value = []
  } else {
    loadingMore.value = true
  }
  error.value = ''
  try {
    const page = await api.lessons({
      from: date.value,
      to: date.value,
      classId: classId.value,
      cursor: reset ? undefined : cursor.value,
      limit: 20
    })
    items.value = reset ? page.items : [...items.value, ...page.items]
    cursor.value = page.nextCursor
  } catch (e) {
    error.value = e.message || '加载失败'
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}

watch([date, classId], () => load(true))
onMounted(async () => {
  loadClasses().catch(() => {})
  await load(true)
})

function open(id) {
  router.push(`/lessons/${id}`)
}
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">{{ isToday ? '今天' : dateLabel }}</h1>
        <p class="page-sub">
          {{ dateLabel }} · 周{{ weekday(date) }}
          <template v-if="!loading"> · {{ items.length }} 节 · 讲了 {{ totalMinutes }} 分钟</template>
        </p>
      </div>
      <div class="head-actions">
        <select v-model="classId" class="input" style="width: auto; padding: 6px 30px 6px 10px">
          <option value="">全部班级</option>
          <option v-for="c in state.classes" :key="c.id" :value="c.id">{{ c.name }}</option>
        </select>
        <button v-if="!isToday" class="btn btn-sm" @click="date = today()">回到今天</button>
        <div class="flex" style="gap: 2px">
          <button class="btn btn-sm btn-ghost" title="前一天" @click="shift(-1)">‹</button>
          <input v-model="date" type="date" class="input" style="width: 132px; padding: 5px 8px" />
          <button class="btn btn-sm btn-ghost" :disabled="isToday" title="后一天" @click="shift(1)">›</button>
        </div>
      </div>
    </div>

    <div v-if="loading" class="lesson-list">
      <div v-for="i in 3" :key="i" class="lesson-item" style="opacity: 0.5">
        <div class="lesson-time"><strong>--:--</strong>第 ? 节</div>
        <div class="lesson-body">
          <div class="lesson-subject">加载中…</div>
          <div class="lesson-summary">正在读取这一天的课堂记录</div>
        </div>
      </div>
    </div>

    <div v-else-if="error" class="card card-pad">
      <p style="color: var(--danger)">{{ error }}</p>
      <button class="btn btn-sm mt-8" @click="load(true)">重试</button>
    </div>

    <div v-else-if="!items.length" class="empty card">
      <div class="empty-mark">◷</div>
      <h3>{{ isToday ? '今天还没有记录' : '这一天没有课' }}</h3>
      <p v-if="isToday">
        采集端在每天早上第一次上课时自动开始。如果一直没数据，先去
        <router-link to="/settings" style="color: var(--accent); text-decoration: underline">设置</router-link>
        里看看设备是不是配对好了。
      </p>
      <p v-else>换个日期看看，或者把班级筛选改成「全部班级」。</p>
    </div>

    <div v-else class="lesson-list">
      <div
        v-for="l in items"
        :key="l.id"
        class="lesson-item"
        role="link"
        tabindex="0"
        @click="open(l.id)"
        @keydown.enter="open(l.id)"
      >
        <div class="lesson-time">
          <strong>{{ hhmm(l.startAt) || '—' }}</strong>
          第 {{ l.period }} 节
        </div>
        <div class="lesson-body">
          <div class="lesson-title">
            <span class="lesson-subject">{{ l.subject || '未命名科目' }}</span>
            <span v-if="l.className" class="lesson-meta">{{ l.className }}</span>
            <span v-if="l.state === 'RECORDING'" class="pill pill-live">
              <span class="dot-live"></span>录制中
            </span>
          </div>
          <div class="lesson-summary">
            {{ l.summaryPreview || `共 ${l.segmentCount} 段转写，还没有摘要` }}
          </div>
          <div class="lesson-flags">
            <span class="pill">{{ l.segmentCount }} 段</span>
            <span class="pill">{{ fmtDuration(l.speechMs) }}</span>
            <span v-if="l.markCount" class="pill pill-amber">★ {{ l.markCount }} 处标记</span>
            <span v-if="l.shotCount" class="pill">{{ l.shotCount }} 张截图</span>
          </div>
        </div>
      </div>

      <button v-if="cursor" class="btn mt-16" style="align-self: center" :disabled="loadingMore" @click="load(false)">
        {{ loadingMore ? '加载中…' : '加载更多' }}
      </button>
    </div>
  </div>
</template>
