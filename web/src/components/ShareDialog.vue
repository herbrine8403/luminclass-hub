<script setup>
import { computed, ref, watch } from 'vue'
import { api } from '../api'
import { toast } from '../store'

const props = defineProps({
  open: { type: Boolean, default: false },
  scope: { type: String, default: 'lesson' },
  refId: { type: String, default: '' },
  title: { type: String, default: '' },
  allowTranscript: { type: Boolean, default: true }
})
const emit = defineEmits(['close'])

const days = ref(30)
const password = ref('')
const withTranscript = ref(false)
const busy = ref(false)
const created = ref(null)
const error = ref('')

const label = computed(() => (props.scope === 'week' ? '这份周报' : props.scope === 'day' ? '这一天的记录' : '这节课'))

watch(
  () => props.open,
  (v) => {
    if (!v) return
    created.value = null
    error.value = ''
    busy.value = false
    password.value = ''
    withTranscript.value = false
    days.value = 30
  }
)

const url = computed(() => (created.value ? `${location.origin}/s/${created.value.token}` : ''))

async function create() {
  busy.value = true
  error.value = ''
  try {
    created.value = await api.makeShare({
      scope: props.scope,
      refId: props.refId,
      title: props.title,
      days: Number(days.value) || 0,
      password: password.value,
      includeTranscript: props.allowTranscript && withTranscript.value
    })
  } catch (e) {
    error.value = e.message || '生成失败'
  } finally {
    busy.value = false
  }
}

async function copy() {
  try {
    await navigator.clipboard.writeText(url.value)
    toast('链接已复制')
  } catch {
    // 局域网 http 下 navigator.clipboard 不可用，退回老办法
    const el = document.createElement('textarea')
    el.value = url.value
    document.body.appendChild(el)
    el.select()
    document.execCommand('copy')
    el.remove()
    toast('链接已复制')
  }
}
</script>

<template>
  <div v-if="open" class="mask" @click.self="emit('close')">
    <div class="modal">
      <h3>分享{{ label }}</h3>

      <template v-if="!created">
        <p class="hint mb-16">
          生成一个只读链接，对方不用登录、也看不到别的班级。默认只给摘要和作业。
        </p>

        <label class="field">
          <span>有效期</span>
          <select v-model="days" class="input">
            <option :value="7">7 天</option>
            <option :value="30">30 天</option>
            <option :value="90">90 天</option>
            <option :value="0">永久（需手动撤销）</option>
          </select>
        </label>

        <label class="field">
          <span>访问口令（可留空）</span>
          <input v-model="password" class="input" placeholder="留空则拿到链接即可查看" />
        </label>

        <label v-if="allowTranscript" class="field check">
          <input v-model="withTranscript" type="checkbox" />
          <span>
            附带完整实录
            <em>实录里常有老师点名和别班学生姓名，建议保持关闭。</em>
          </span>
        </label>

        <p v-if="error" class="small mb-8" style="color: var(--danger)">{{ error }}</p>

        <div class="flex mt-16" style="gap: 8px; justify-content: flex-end">
          <button class="btn" @click="emit('close')">取消</button>
          <button class="btn btn-primary" :disabled="busy" @click="create">
            {{ busy ? '生成中…' : '生成链接' }}
          </button>
        </div>
      </template>

      <template v-else>
        <p class="hint mb-8">链接已生成，复制后发给对方：</p>
        <div class="link-box">{{ url }}</div>
        <p class="hint mt-8">
          {{ created.expiresAt ? `有效期至 ${created.expiresAt}` : '永久有效，可在设置页撤销' }}
          <template v-if="created.hasPassword"> · 需要口令</template>
        </p>
        <div class="flex mt-16" style="gap: 8px; justify-content: flex-end">
          <button class="btn" @click="emit('close')">关闭</button>
          <button class="btn btn-primary" @click="copy">复制链接</button>
        </div>
      </template>
    </div>
  </div>
</template>

<style scoped>
.field {
  display: block;
  margin-bottom: 12px;
  font-size: 13px;
  color: var(--muted);
}

.field > span {
  display: block;
  margin-bottom: 0;
}

.field.check > span {
  margin-bottom: 0;
}

.field.check {
  /* 本组件的 .field 是 block，全局的 .field 是纵向 flex，两处都要显式覆盖成横向 */
  display: flex;
  flex-direction: row;
  align-items: flex-start;
  gap: 9px;
  color: var(--ink-2);
  font-size: 13.5px;
}

.field.check input {
  margin-top: 3px;
}

.field.check em {
  display: block;
  font-style: normal;
  color: var(--faint);
  font-size: 12.5px;
  line-height: 1.5;
  margin-top: 2px;
}

.link-box {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12.5px;
  background: var(--surface-2);
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 9px 11px;
  word-break: break-all;
  line-height: 1.55;
}
</style>
