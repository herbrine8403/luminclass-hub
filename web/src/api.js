export class ApiError extends Error {
  constructor(code, message, hint) {
    super(message)
    this.code = code
    this.hint = hint
  }
}

/**
 * 所有请求的唯一入口。
 *
 * 两个约定必须是硬的：
 * 1. 非 JSON 响应直接报错——0.2.x 时代 401 返回合法 JSON，fetch 不抛，
 *    页面就静默渲染成「暂无数据」，查了半天才发现是没登录。
 * 2. 401 统一广播事件，由 App 决定跳登录页，页面自己不用各写一遍。
 */
async function request(path, { method = 'GET', body, raw = false } = {}) {
  const res = await fetch(`/api/v2${path}`, {
    method,
    credentials: 'same-origin',
    headers: body ? { 'Content-Type': 'application/json' } : undefined,
    body: body ? JSON.stringify(body) : undefined
  })

  if (raw) return res

  const ct = res.headers.get('content-type') || ''
  if (!ct.includes('application/json')) {
    throw new ApiError('bad_response', `服务端返回了非 JSON（HTTP ${res.status}）`, '多半是服务没起来，或者被反向代理拦了')
  }

  const data = await res.json()
  if (res.status === 401) {
    window.dispatchEvent(new CustomEvent('lc:unauthorized'))
    throw new ApiError(data.code || 'unauthorized', data.message || '需要登录', data.hint)
  }
  if (!res.ok || data.ok === false) {
    throw new ApiError(data.code || `http_${res.status}`, data.message || '请求失败', data.hint)
  }
  return data
}

export const api = {
  me: () => request('/me'),
  login: (password) => request('/auth/login', { method: 'POST', body: { password } }),
  logout: () => request('/auth/logout', { method: 'POST' }),
  changePassword: (oldPassword, newPassword) =>
    request('/auth/password', { method: 'POST', body: { oldPassword, newPassword } }),

  lessons: (params = {}) => request('/lessons?' + new URLSearchParams(clean(params))),
  lesson: (id) => request(`/lessons/${encodeURIComponent(id)}`),
  segments: (id, afterSeq = 0) => request(`/lessons/${encodeURIComponent(id)}/segments?afterSeq=${afterSeq}`),
  patchLesson: (id, patch) => request(`/lessons/${encodeURIComponent(id)}`, { method: 'PATCH', body: patch }),
  deleteLesson: (id) => request(`/lessons/${encodeURIComponent(id)}`, { method: 'DELETE' }),
  patchSegment: (id, text) => request(`/segments/${id}`, { method: 'PATCH', body: { text } }),

  search: (q, params = {}) => request('/search?' + new URLSearchParams(clean({ q, ...params }))),

  marks: (lessonId) => request('/marks?' + new URLSearchParams(clean({ lessonId }))),
  addMark: (body) => request('/marks', { method: 'POST', body }),
  deleteMark: (id) => request(`/marks/${id}`, { method: 'DELETE' }),

  classes: () => request('/classes'),
  renameClass: (id, name) => request(`/classes/${encodeURIComponent(id)}`, { method: 'PATCH', body: { name } }),
  overview: (range = 7) => request(`/stats/overview?range=${range}d`),
  classStats: (id) => request(`/stats/class/${encodeURIComponent(id)}`),

  settings: () => request('/settings'),
  saveSettings: (patch) => request('/settings', { method: 'POST', body: patch }),
  testLlm: () => request('/settings/test', { method: 'POST' }),

  devices: () => request('/devices'),
  pair: (name, platform) => request('/devices/pair', { method: 'POST', body: { name, platform } }),
  revokeDevice: (id) => request(`/devices/${id}/revoke`, { method: 'POST' }),

  exportZip: () => request('/export'),
  downloadUrl: (file) => `/api/v2/export/download?file=${encodeURIComponent(file)}`,
  backup: () => request('/backup', { method: 'POST' }),
  maintenance: () => request('/maintenance/stats'),

  assignments: (params = {}) => request('/assignments?' + new URLSearchParams(clean(params))),
  addAssignment: (body) => request('/assignments', { method: 'POST', body }),
  patchAssignment: (id, body) => request(`/assignments/${id}`, { method: 'PATCH', body }),
  deleteAssignment: (id) => request(`/assignments/${id}`, { method: 'DELETE' }),
  extractAssignments: (body) => request('/assignments/extract', { method: 'POST', body }),

  digests: {
    all: (scope = 'day') => request(`/digests?scope=${scope}`),
    get: (classId, date, scope = 'day') =>
      request(`/digests/${encodeURIComponent(classId)}/${encodeURIComponent(date)}?scope=${scope}`)
  },
  makeDigest: (body) => request('/digests', { method: 'POST', body }),
  jobs: (id) => request(`/jobs/${id}`),
  ask: (body) => request('/ask', { method: 'POST', body }),
  askLegacy: (body) =>
    fetch('/api/ask', {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    }).then((r) => r.json()),

  shares: () => request('/shares'),
  makeShare: (body) => request('/shares', { method: 'POST', body }),
  deleteShare: (id) => request(`/shares/${id}`, { method: 'DELETE' })
}

function clean(o) {
  const out = {}
  for (const [k, v] of Object.entries(o)) {
    if (v !== undefined && v !== null && v !== '') out[k] = v
  }
  return out
}
