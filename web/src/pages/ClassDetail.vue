<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../api'
import { fmtDuration, hhmm, weekday } from '../store'

const route = useRoute()
const router = useRouter()
const stats = ref(null)
const items = ref([])
const cursor = ref(null)
const loading = ref(true)
const error = ref('')

const maxDay = computed(() => Math.max(1, ...(stats.value?.days || []).map((d) => d.lessons)))
const maxSubject = computed(() => Math.max(1, ...(stats.value?.subjects || []).map((d) => d.lessons)))

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [s, page] = await Promise.all([
      api.classStats(route.params.id),
      api.lessons({ classId: route.params.id, limit: 20 })
    ])
    stats.value = s
    items.value = page.items
    cursor.value = page.nextCursor
  } catch (e) {
    error.value = e.message || '加载失败'
  } finally {
    loading.value = false
  }
}

async function more() {
  const page = await api.lessons({ classId: route.params.id, cursor: cursor.value, limit: 20 })
  items.value = [...items.value, ...page.items]
  cursor.value = page.nextCursor
}

watch(() => route.params.id, load)
onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <button class="btn btn-sm btn-ghost" style="padding-left: 0" @click="router.back()">‹ 返回</button>
        <h1 class="page-title" style="margin-top: 4px">{{ items[0]?.className || route.params.id }}</h1>
        <p v-if="stats" class="page-sub">{{ stats.lessons }} 节课 · 累计 {{ fmtDuration(stats.speechMs) }}</p>
      </div>
    </div>

    <div v-if="error" class="card card-pad" style="color: var(--danger)">{{ error }}</div>

    <template v-else-if="stats">
      <div class="card card-pad mb-16">
        <div class="flex between mb-8">
          <strong style="font-size: 13px">学科分布</strong>
          <span class="hint">按课次</span>
        </div>
        <div v-for="s in stats.subjects" :key="s.name" style="margin: 7px 0">
          <div class="flex between small">
            <span>{{ s.name }}</span>
            <span class="faint">{{ s.lessons }} 节 · {{ fmtDuration(s.speechMs) }}</span>
          </div>
          <div style="height: 5px; background: var(--surface-2); border-radius: 3px; margin-top: 3px">
            <div
              style="height: 5px; background: var(--accent); opacity: 0.55; border-radius: 3px"
              :style="{ width: (s.lessons / maxSubject) * 100 + '%' }"
            ></div>
          </div>
        </div>
      </div>

      <div class="card card-pad mb-16">
        <div class="flex between mb-8">
          <strong style="font-size: 13px">最近的上课节奏</strong>
          <span class="hint">{{ stats.days.length }} 天</span>
        </div>
        <div class="bars">
          <div
            v-for="d in stats.days"
            :key="d.date"
            class="bar"
            :style="{ height: Math.max(3, (d.lessons / maxDay) * 100) + '%' }"
            :title="`${d.date}：${d.lessons} 节`"
          ></div>
        </div>
        <div class="bar-labels">
          <span v-for="d in stats.days" :key="d.date">{{ d.date.slice(8) }}</span>
        </div>
      </div>

      <h2 style="font-size: 14px; font-weight: 650; margin: 20px 0 10px">课程记录</h2>
      <div class="lesson-list">
        <div
          v-for="l in items"
          :key="l.id"
          class="lesson-item"
          role="link"
          tabindex="0"
          @click="router.push(`/lessons/${l.id}`)"
          @keydown.enter="router.push(`/lessons/${l.id}`)"
        >
          <div class="lesson-time">
            <strong>{{ l.date.slice(5) }}</strong>
            周{{ weekday(l.date) }}
          </div>
          <div class="lesson-body">
            <div class="lesson-title">
              <span class="lesson-subject">{{ l.subject || '未命名科目' }}</span>
              <span class="lesson-meta">第 {{ l.period }} 节 · {{ hhmm(l.startAt) }}</span>
            </div>
            <div class="lesson-summary">{{ l.summaryPreview || `${l.segmentCount} 段转写` }}</div>
          </div>
        </div>
        <button v-if="cursor" class="btn mt-16" style="align-self: center" @click="more">加载更多</button>
      </div>
    </template>
  </div>
</template>
