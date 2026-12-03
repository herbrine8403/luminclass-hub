<script setup>
import { onMounted, ref } from 'vue'
import { api } from '../api'
import { state, loadClasses } from '../store'

const loading = ref(true)

onMounted(async () => {
  try {
    await loadClasses(true)
  } finally {
    loading.value = false
  }
})

async function rename(c) {
  const name = prompt('班级名称', c.name)
  if (!name || name === c.name) return
  await api.renameClass(c.id, name)
  await loadClasses(true)
}
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">班级</h1>
        <p class="page-sub">{{ state.classes.length }} 个班，按最近一次上课排序</p>
      </div>
    </div>

    <div v-if="loading" class="card card-pad muted small">加载中…</div>

    <div v-else-if="!state.classes.length" class="empty card">
      <div class="empty-mark">▤</div>
      <h3>还没有班级</h3>
      <p>班级是随课堂记录自动出现的。等采集端上报第一节课，这里就会有。</p>
    </div>

    <div v-else class="lesson-list">
      <div
        v-for="c in state.classes"
        :key="c.id"
        class="lesson-item"
        role="link"
        tabindex="0"
        @click="$router.push(`/classes/${c.id}`)"
        @keydown.enter="$router.push(`/classes/${c.id}`)"
      >
        <div class="lesson-body">
          <div class="lesson-title">
            <span class="lesson-subject">{{ c.name }}</span>
            <span class="pill">{{ c.lessons }} 节</span>
          </div>
          <div class="lesson-meta mt-8">最近一次 {{ c.lastDate || '—' }} · {{ c.id }}</div>
        </div>
        <button class="btn btn-sm btn-ghost" @click.stop="rename(c)">改名</button>
      </div>
    </div>
  </div>
</template>
