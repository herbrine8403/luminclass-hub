<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '../api'
import { loadClasses, state, today } from '../store'

const router = useRouter()

const classId = ref('')
const date = ref(today())
const question = ref('')
const answer = ref('')
const citations = ref([])
const model = ref('')
const error = ref('')
const busy = ref(false)

const samples = ['这节课讲了什么重点', '老师布置了什么作业', '有哪些地方我没听懂']

/** 把答案里的 [1][3] 换成可点的上标，点一下跳到对应课堂的原句。 */
const answerParts = computed(() => {
  const text = answer.value || ''
  const out = []
  const re = /\[(\d+)\]/g
  let last = 0
  let m
  while ((m = re.exec(text)) !== null) {
    if (m.index > last) out.push({ t: 'text', v: text.slice(last, m.index) })
    const n = Number(m[1])
    out.push({ t: 'cite', n, ok: n >= 1 && n <= citations.value.length })
    last = m.index + m[0].length
  }
  if (last < text.length) out.push({ t: 'text', v: text.slice(last) })
  return out
})

async function ask() {
  const q = question.value.trim()
  if (!q || busy.value) return
  busy.value = true
  answer.value = ''
  citations.value = []
  error.value = ''
  try {
    const res = await api.ask({
      question: q,
      classId: classId.value || undefined,
      date: date.value || undefined
    })
    citations.value = res.citations || []
    model.value = res.model || ''
    if (res.ok) answer.value = res.answer
    else error.value = res.answer || '回答失败'
  } catch (e) {
    error.value = e.message || '网络错误'
  } finally {
    busy.value = false
  }
}

function openCite(c) {
  if (!c.ok) return
  const cite = citations.value[c.n - 1]
  if (!cite) return
  router.push(`/lessons/${cite.lessonId}?t=${cite.atMs}`)
}

function mmss(ms) {
  const s = Math.floor((ms || 0) / 1000)
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
}

onMounted(async () => {
  await loadClasses()
  if (state.classes.length) classId.value = state.classes[0].id
})
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">问一问</h1>
        <p class="page-sub">从课堂记录里找依据再回答，每句结论都标出处。</p>
      </div>
    </div>

    <div class="flex mb-16 wrap-gap">
      <select v-model="classId" class="input" style="width: auto; padding: 6px 30px 6px 10px">
        <option value="">全部班级</option>
        <option v-for="c in state.classes" :key="c.id" :value="c.id">{{ c.name }}</option>
      </select>
      <input v-model="date" type="date" class="input" style="width: 140px; padding: 5px 8px" />
      <button v-if="date" class="btn btn-sm btn-ghost" @click="date = ''">不限日期</button>
    </div>

    <div class="card card-pad mb-16">
      <div class="flex wrap-gap">
        <input
          v-model="question"
          class="input grow"
          placeholder="比如：浮力那节课老师是怎么解释的？"
          style="min-width: 200px"
          @keydown.enter="ask"
        />
        <button class="btn btn-primary" :disabled="busy || !question.trim()" @click="ask">
          {{ busy ? '翻记录中…' : '提问' }}
        </button>
      </div>
      <div class="flex mt-8 wrap-gap" style="gap: 6px">
        <button v-for="s in samples" :key="s" class="pill" style="cursor: pointer" @click="question = s; ask()">
          {{ s }}
        </button>
      </div>
    </div>

    <div v-if="busy" class="card card-pad muted small">正在检索转写并整理…</div>

    <div v-else-if="error" class="card card-pad" style="color: var(--danger)">
      {{ error }}
      <p class="hint mt-8">没有 Key 时也能用：会直接把最相关的几句原话列出来。</p>
    </div>

    <template v-else-if="answer">
      <article class="card card-pad mb-16">
        <div class="prose answer">
          <template v-for="(p, i) in answerParts" :key="i">
            <span v-if="p.t === 'text'" style="white-space: pre-wrap">{{ p.v }}</span>
            <button v-else class="cite" :class="{ dead: !p.ok }" @click="openCite(p)">{{ p.n }}</button>
          </template>
        </div>
        <p class="hint mt-16">
          {{ model && model !== 'local' ? `模型 ${model}` : '本地检索' }} · 依据 {{ citations.length }} 条原文，点数字可回到课堂原句
        </p>
      </article>

      <section v-if="citations.length" class="card">
        <div class="card-head">
          <strong>依据</strong>
          <span class="hint">{{ citations.length }} 条</span>
        </div>
        <div class="rows">
          <div v-for="(c, i) in citations" :key="i" class="row cite-row" @click="openCite({ ok: true, n: i + 1 })">
            <div class="row-main">
              <div class="row-title">
                <span class="cite-n">{{ i + 1 }}</span>
                {{ c.subject || '课堂' }} · {{ c.date }} · {{ mmss(c.atMs) }}
              </div>
              <div class="row-sub clamp2">{{ c.text }}</div>
            </div>
          </div>
        </div>
      </section>
    </template>

    <div v-else class="empty card">
      <div class="empty-mark"></div>
      <h3>问一句</h3>
      <p>它不替你想，只把课堂上真说过的话找出来，并告诉你在哪一节、第几分钟。</p>
    </div>
  </div>
</template>

<style scoped>
.answer {
  line-height: 1.85;
  font-size: 15px;
}

.cite {
  display: inline-block;
  min-width: 17px;
  height: 17px;
  line-height: 17px;
  padding: 0 4px;
  margin: 0 1px;
  border: 0;
  border-radius: 4px;
  background: var(--accent-soft);
  color: var(--accent-ink);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transform: translateY(-1px);
}

.cite:hover {
  background: #d6e5dc;
}

.cite.dead {
  background: var(--line);
  color: var(--faint);
  cursor: default;
}

.cite-row {
  cursor: pointer;
}

.cite-row:hover {
  background: var(--surface-2);
}

.cite-n {
  display: inline-block;
  min-width: 16px;
  text-align: center;
  color: var(--faint);
  font-size: 11px;
  margin-right: 6px;
  font-variant-numeric: tabular-nums;
}

.clamp2 {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
</style>
