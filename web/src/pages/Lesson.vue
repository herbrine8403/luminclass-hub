<script setup>
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../api'
import { fmtDuration, hhmm, mmss, toast, weekday } from '../store'
import ShareDialog from '../components/ShareDialog.vue'

const route = useRoute()
const router = useRouter()

const detail = ref(null)
const segments = ref([])
const marks = ref([])
const loading = ref(true)
const error = ref('')
const tab = ref('summary')
const editingId = ref(null)
const draft = ref('')
const saving = ref(false)
const shareOpen = ref(false)

const item = computed(() => detail.value?.item)
const markSet = computed(() => new Set(marks.value.map((m) => m.atMs)))

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [d, s, m] = await Promise.all([
      api.lesson(route.params.id),
      api.segments(route.params.id),
      api.marks(route.params.id)
    ])
    detail.value = d
    segments.value = s
    marks.value = m
    await nextTick()
    jumpToQuery()
  } catch (e) {
    error.value = e.message || '加载失败'
  } finally {
    loading.value = false
  }
}

function jumpToQuery() {
  const t = Number(route.query.t)
  if (!Number.isFinite(t) || !segments.value.length) return
  tab.value = 'transcript'
  nextTick(() => {
    // 找最后一个 startMs <= t 的段落：这正是「那一刻在讲什么」
    let target = segments.value[0]
    for (const s of segments.value) {
      if (s.startMs <= t) target = s
      else break
    }
    const el = document.getElementById('seg-' + target.id)
    if (!el) return
    el.scrollIntoView({ block: 'center', behavior: 'smooth' })
    el.querySelector('.seg-text')?.classList.add('flash')
    setTimeout(() => el.querySelector('.seg-text')?.classList.remove('flash'), 2200)
  })
}

function startEdit(seg) {
  editingId.value = seg.id
  draft.value = seg.text
}

async function saveEdit(seg) {
  if (!draft.value.trim()) return
  saving.value = true
  try {
    await api.patchSegment(seg.id, draft.value.trim())
    seg.text = draft.value.trim()
    seg.edited = true
    editingId.value = null
    toast('已保存，搜索会立刻用新内容')
  } catch (e) {
    toast(e.message || '保存失败', 'error')
  } finally {
    saving.value = false
  }
}

async function toggleStar(seg) {
  const existing = marks.value.find((m) => Math.abs(m.atMs - seg.startMs) < 1500 && m.kind === 'star')
  if (existing) {
    await api.deleteMark(existing.id)
    marks.value = marks.value.filter((m) => m.id !== existing.id)
  } else {
    const m = await api.addMark({ lessonId: item.value.id, atMs: seg.startMs, kind: 'star', text: seg.text.slice(0, 40) })
    marks.value = [...marks.value, m]
  }
}

function shotUrl(file) {
  return `/api/v2/lessons/${item.value.id}/shots/${encodeURIComponent(file)}`
}

function isMarked(seg) {
  return marks.value.some((m) => Math.abs(m.atMs - seg.startMs) < 1500)
}

watch(() => route.query.t, jumpToQuery)
onMounted(load)

async function removeLesson() {
  if (!confirm('删除这节课？转写和摘要都会一起删掉（数据仍可从备份恢复）。')) return
  await api.deleteLesson(item.value.id)
  toast('已删除')
  router.push('/')
}
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <button class="btn btn-sm btn-ghost" style="padding-left: 0" @click="router.back()">‹ 返回</button>
        <h1 class="page-title" style="margin-top: 4px">
          <template v-if="loading">加载中…</template>
          <template v-else-if="item">{{ item.subject || '未命名科目' }} · 第 {{ item.period }} 节</template>
          <template v-else>找不到这节课</template>
        </h1>
        <p v-if="item" class="page-sub">
          {{ item.date }} 周{{ weekday(item.date) }} · {{ hhmm(item.startAt) }}–{{ hhmm(item.endAt) || '?' }} ·
          {{ item.className || item.classId }} · {{ fmtDuration(item.speechMs) }} · {{ item.segmentCount }} 段
        </p>
      </div>
    </div>

    <div v-if="error" class="card card-pad">
      <p style="color: var(--danger)">{{ error }}</p>
      <router-link to="/" class="btn btn-sm mt-8">回今日</router-link>
    </div>

    <template v-else-if="detail">
      <div class="flex mb-16" style="gap: 4px; border-bottom: 1px solid var(--line); padding-bottom: 2px">
        <button
          v-for="t in [
            { k: 'summary', label: '摘要' },
            { k: 'transcript', label: `全文 ${segments.length}` },
            { k: 'shots', label: `截图 ${detail.shots.length}` },
            { k: 'marks', label: `标记 ${marks.length}` }
          ]"
          :key="t.k"
          class="btn btn-ghost btn-sm"
          :style="tab === t.k ? 'color: var(--accent-ink); font-weight: 650; box-shadow: inset 0 -2px 0 var(--accent)' : ''"
          @click="tab = t.k"
        >
          {{ t.label }}
        </button>
        <span style="flex: 1"></span>
        <button class="btn btn-sm" @click="shareOpen = true">分享</button>
        <button class="btn btn-sm btn-danger" @click="removeLesson">删除</button>
      </div>

      <!-- 摘要 -->
      <section v-if="tab === 'summary'" class="card card-pad">
        <div v-if="detail.summary" class="prose">
          <p v-for="(line, i) in detail.summary.split('\n')" :key="i" :style="line.startsWith('#') ? 'font-weight:650;margin-top:10px' : ''">
            {{ line.replace(/^#+\s*/, '') }}
          </p>
        </div>
        <div v-else class="empty" style="padding: 28px 8px">
          <div class="empty-mark">≡</div>
          <h3>还没有摘要</h3>
          <p>去「报告」页生成这一天的终稿，或者先看全文。</p>
        </div>
        <p v-if="detail.summaryModel" class="hint mt-16">
          由 {{ detail.summaryModel === 'local' ? '本地拼接（未配置模型）' : detail.summaryModel }} 生成
        </p>
      </section>

      <!-- 全文 -->
      <section v-else-if="tab === 'transcript'" class="card card-pad">
        <div v-if="!segments.length" class="empty" style="padding: 28px 8px">
          <h3>这节课没有转写内容</h3>
          <p>采集端可能只上传了元数据。检查客户端的转写是否成功。</p>
        </div>
        <div v-else class="rail">
          <div
            v-for="seg in segments"
            :id="'seg-' + seg.id"
            :key="seg.id"
            class="seg"
            :class="{ marked: isMarked(seg) }"
          >
            <div class="seg-time">{{ mmss(seg.startMs) }}</div>
            <div style="flex: 1; min-width: 0">
              <template v-if="editingId === seg.id">
                <textarea v-model="draft" class="seg-edit" rows="3" @keydown.esc="editingId = null" />
                <div class="flex mt-8" style="gap: 6px">
                  <button class="btn btn-sm btn-primary" :disabled="saving" @click="saveEdit(seg)">保存</button>
                  <button class="btn btn-sm" @click="editingId = null">取消</button>
                  <span class="hint">Esc 也能取消</span>
                </div>
              </template>
              <template v-else>
                <div class="seg-text" @dblclick="startEdit(seg)" @click="startEdit(seg)">
                  {{ seg.text }}<span v-if="seg.edited" class="seg-edited">已修正</span>
                </div>
              </template>
            </div>
            <button
              class="btn btn-sm btn-ghost"
              :style="isMarked(seg) ? 'color: var(--amber)' : 'color: #b9b3a6'"
              :title="isMarked(seg) ? '取消星标' : '标记这一段'"
              @click="toggleStar(seg)"
            >
              ★
            </button>
          </div>
        </div>
        <p class="hint mt-16">点任意一段就能改错字；改完立刻能被全文搜索到。</p>
      </section>

      <!-- 截图 -->
      <section v-else-if="tab === 'shots'" class="card card-pad">
        <div v-if="!detail.shots.length" class="empty" style="padding: 28px 8px">
          <h3>没有截图</h3>
          <p>采集端要么没开截图，要么这一节没有触发。</p>
        </div>
        <div v-else>
          <div v-for="s in detail.shots" :key="s.id" class="mb-16">
            <div class="hint mb-8">{{ mmss(s.atMs) }} · {{ s.file }}</div>
            <img
              :src="shotUrl(s.file)"
              alt="课堂截图"
              style="max-width: 100%; border: 1px solid var(--line); border-radius: 8px"
            />
          </div>
        </div>
      </section>

      <!-- 标记 -->
      <section v-else class="card card-pad">
        <div v-if="!marks.length" class="empty" style="padding: 28px 8px">
          <div class="empty-mark">★</div>
          <h3>还没有标记</h3>
          <p>在全文里点段落右边的星号，就能把「这里要重讲」标出来。</p>
        </div>
        <div v-else class="rows">
          <div v-for="m in marks" :key="m.id" class="row">
            <div class="row-main">
              <div class="row-title">{{ m.text || '（无备注）' }}</div>
              <div class="row-sub">{{ mmss(m.atMs) }}</div>
            </div>
            <button class="btn btn-sm btn-ghost" @click="api.deleteMark(m.id).then(() => (marks = marks.filter((x) => x.id !== m.id)))">
              移除
            </button>
          </div>
        </div>
      </section>
    </template>
  </div>

    <ShareDialog
      :open="shareOpen"
      scope="lesson"
      :ref-id="route.params.id"
      :title="item ? `${item.subject || '课堂'} · 第 ${item.period} 节` : '课堂记录'"
      @close="shareOpen = false"
    />
</template>
