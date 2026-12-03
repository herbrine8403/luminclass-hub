<script setup>
import { computed, onMounted, ref } from 'vue'
import { api } from '../api'
import { loadClasses, state, today, toast } from '../store'

const classId = ref('')
const date = ref(today())
const items = ref([])
const loading = ref(true)
const extracting = ref(false)
const showDone = ref(false)
const newText = ref('')

const visible = computed(() => (showDone.value ? items.value : items.value.filter((x) => !x.done)))
const todo = computed(() => items.value.filter((x) => !x.done).length)

async function load() {
  loading.value = true
  try {
    items.value = await api.assignments({ classId: classId.value })
  } catch (e) {
    toast(e.message || '加载失败', 'error')
  } finally {
    loading.value = false
  }
}

async function extract() {
  if (!classId.value) return toast('先选班级', 'error')
  extracting.value = true
  try {
    const r = await api.extractAssignments({ classId: classId.value, date: date.value })
    toast(r.added ? `抽出 ${r.added} 条` : '这一天的原话里没有新的作业')
    await load()
  } catch (e) {
    toast(e.message || '抽取失败', 'error')
  } finally {
    extracting.value = false
  }
}

async function toggle(a) {
  a.done = !a.done
  await api.patchAssignment(a.id, { done: a.done })
}

async function remove(a) {
  if (!confirm('删掉这条作业？')) return
  await api.deleteAssignment(a.id)
  items.value = items.value.filter((x) => x.id !== a.id)
}

async function add() {
  const text = newText.value.trim()
  if (!text || !classId.value) return
  const dto = await api.addAssignment({ classId: classId.value, text, dueDate: date.value, source: 'manual' })
  items.value = [dto, ...items.value]
  newText.value = ''
}

function dueLabel(d) {
  if (!d) return ''
  if (d === today()) return '今天'
  const diff = (new Date(d) - new Date(today())) / 86400000
  if (diff === 1) return '明天'
  if (diff === -1) return '昨天'
  return d.slice(5)
}

onMounted(async () => {
  await loadClasses()
  if (state.classes.length) classId.value = state.classes[0].id
  await load()
})
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">作业</h1>
        <p class="page-sub">{{ todo }} 条待办 · 从课堂原话里抽，也可以手动加</p>
      </div>
      <div class="head-actions">
        <select v-model="classId" class="input" style="width: auto; padding: 6px 30px 6px 10px" @change="load">
          <option value="" disabled>选班级</option>
          <option v-for="c in state.classes" :key="c.id" :value="c.id">{{ c.name }}</option>
        </select>
        <input v-model="date" type="date" class="input" style="width: 132px; padding: 5px 8px" />
        <button class="btn btn-primary" :disabled="extracting || !classId" @click="extract">
          {{ extracting ? '扫描中…' : '从这天抽取' }}
        </button>
      </div>
    </div>

    <div class="card card-pad mb-16">
      <div class="flex wrap-gap">
        <input v-model="newText" class="input grow" placeholder="手动补一条，比如：背《岳阳楼记》第三段" style="min-width: 200px" @keydown.enter="add" />
        <button class="btn" :disabled="!newText.trim()" @click="add">添加</button>
      </div>
    </div>

    <div class="flex between mb-8">
      <span class="hint">{{ visible.length }} 条</span>
      <label class="hint flex" style="gap: 5px; cursor: pointer">
        <input v-model="showDone" type="checkbox" /> 显示已完成
      </label>
    </div>

    <div v-if="loading" class="card card-pad muted small">加载中…</div>

    <div v-else-if="!visible.length" class="empty card">
      <div class="empty-mark">✓</div>
      <h3>{{ showDone ? '还没有作业记录' : '没有待办' }}</h3>
      <p>点右上角「从这天抽取」，会扫描课堂原话里像「把练习册第三页做完」这样的句子。</p>
    </div>

    <div v-else class="rows card card-pad">
      <div v-for="a in visible" :key="a.id" class="row">
        <div class="flex" style="gap: 10px; min-width: 0">
          <input type="checkbox" :checked="a.done" @change="toggle(a)" />
          <div class="row-main">
            <div class="row-title" :style="a.done ? 'text-decoration: line-through; color: var(--faint)' : ''">
              {{ a.text }}
            </div>
            <div class="row-sub">
              <span v-if="a.subject">{{ a.subject }} · </span>
              <span v-if="a.dueDate">{{ dueLabel(a.dueDate) }} · </span>
              <span>{{ a.source === 'rule' ? '从课堂抽取' : '手动添加' }}</span>
            </div>
          </div>
        </div>
        <button class="btn btn-sm btn-ghost" @click="remove(a)">删除</button>
      </div>
    </div>
  </div>
</template>
