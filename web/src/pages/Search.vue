<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../api'
import { loadClasses, mmss, state, weekday } from '../store'

const route = useRoute()
const router = useRouter()
const q = ref('')
const classId = ref('')
const hits = ref([])
const loading = ref(false)
const searched = ref('')
const took = ref(0)

let timer = null

function esc(s) {
  return s.replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]))
}

function highlight(text, term) {
  const safe = esc(text)
  if (!term) return safe
  const re = new RegExp(esc(term).replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'gi')
  return safe.replace(re, (m) => `<mark>${m}</mark>`)
}

async function run() {
  const term = q.value.trim()
  if (term.length < 2) {
    hits.value = []
    searched.value = term
    return
  }
  loading.value = true
  const t0 = performance.now()
  try {
    const page = await api.search(term, { classId: classId.value, limit: 40 })
    hits.value = page.items
    searched.value = term
    took.value = Math.round(performance.now() - t0)
  } catch (e) {
    hits.value = []
  } finally {
    loading.value = false
  }
}

watch([q, classId], () => {
  clearTimeout(timer)
  timer = setTimeout(run, 280)
})

onMounted(async () => {
  await loadClasses().catch(() => {})
  // 支持 /search?q=浮力 直接带词进来：从详情页、聊天记录里贴链接时不该还得重打一遍
  const preset = String(route.query.q || '').trim()
  if (preset) {
    q.value = preset
    run()
  }
})

const grouped = computed(() => {
  const map = new Map()
  for (const h of hits.value) {
    const key = h.lessonId
    if (!map.has(key)) map.set(key, { ...h, lines: [] })
    map.get(key).lines.push(h)
  }
  return [...map.values()]
})

function open(h) {
  router.push(`/lessons/${h.lessonId}?t=${h.atMs}`)
}
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">搜索</h1>
        <p class="page-sub">
          <template v-if="searched && searched.length >= 2">
            「{{ searched }}」命中 {{ hits.length }} 段，{{ took }} ms
          </template>
          <template v-else>搜课堂原话。两个字也行（会自动回退模糊匹配）。</template>
        </p>
      </div>
    </div>

    <div class="flex mb-16 wrap-gap">
      <input
        v-model="q"
        class="input grow"
        placeholder="比如：浮力、阿基米德、作业"
        autofocus
        style="min-width: 200px"
      />
      <select v-model="classId" class="input" style="width: auto; padding: 6px 30px 6px 10px">
        <option value="">全部班级</option>
        <option v-for="c in state.classes" :key="c.id" :value="c.id">{{ c.name }}</option>
      </select>
    </div>

    <div v-if="loading" class="card card-pad muted small">正在查…</div>

    <div v-else-if="q.trim().length === 1" class="empty card">
      <div class="empty-mark">⌕</div>
      <h3>再打一个字</h3>
      <p>单个汉字会命中太多无关内容，至少输入两个字。</p>
    </div>

    <div v-else-if="searched && !hits.length" class="empty card">
      <div class="empty-mark">⌕</div>
      <h3>没有找到「{{ searched }}」</h3>
      <p>换个说法试试。转写是语音识别的结果，可能有错字——那种情况下搜相邻的句子更容易命中。</p>
    </div>

    <div v-else-if="!searched" class="empty card">
      <div class="empty-mark">⌕</div>
      <h3>找一句话</h3>
      <p>期末想找「上次讲浮力是哪天」，搜这个词就能直接跳到那一分钟。</p>
    </div>

    <div v-else class="lesson-list">
      <div v-for="g in grouped" :key="g.lessonId" class="lesson-item" role="link" tabindex="0" @click="open(g)" @keydown.enter="open(g)">
        <div class="lesson-time">
          <strong>{{ g.date.slice(5) }}</strong>
          周{{ weekday(g.date) }}
        </div>
        <div class="lesson-body">
          <div class="lesson-title">
            <span class="lesson-subject">{{ g.subject || '未命名科目' }}</span>
            <span class="lesson-meta">{{ g.className }}</span>
            <span class="pill">{{ g.lines.length }} 处</span>
          </div>
          <div v-for="l in g.lines.slice(0, 3)" :key="l.segmentId" class="mt-8 small">
            <span class="faint mono" style="margin-right: 6px">{{ mmss(l.atMs) }}</span>
            <span v-html="highlight(l.snippet, searched)" />
          </div>
          <div v-if="g.lines.length > 3" class="hint mt-8">还有 {{ g.lines.length - 3 }} 处，点进去看</div>
        </div>
      </div>
    </div>
  </div>
</template>
