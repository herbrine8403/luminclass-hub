package com.luminclass.hub

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Routing
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/**
 * 家长/学生看到的只读页。
 *
 * 服务端直接吐 HTML，不带前端 bundle：访客多半在手机上、网络一般，
 * 为了看一页摘要去下 90 KB 的 Vue 不值得，也不该把登录态相关代码送到这个页面。
 */
fun Routing.shareRoutes() {
    get("/s/{token}") {
        val token = call.parameters["token"].orEmpty()
        val row = Shares.resolve(token)
        if (row == null) {
            call.respondText(gonePage("链接无效或已过期"), ContentType.Text.Html, HttpStatusCode.NotFound)
            return@get
        }
        if (row.passwordHash != null) {
            call.respondText(passwordPage(token, null), ContentType.Text.Html)
            return@get
        }
        render(call, row)
    }

    post("/s/{token}") {
        val token = call.parameters["token"].orEmpty()
        val row = Shares.resolve(token)
        if (row == null) {
            call.respondText(gonePage("链接无效或已过期"), ContentType.Text.Html, HttpStatusCode.NotFound)
            return@post
        }
        val pwd = runCatching { call.receiveParameters()["pwd"] }.getOrNull().orEmpty()
        if (!Shares.checkPassword(row, pwd)) {
            call.respondText(passwordPage(token, "口令不对"), ContentType.Text.Html, HttpStatusCode.Unauthorized)
            return@post
        }
        render(call, row)
    }
}

private suspend fun render(call: ApplicationCall, row: Shares.Row) {
    call.response.header("Cache-Control", "no-store")
    // 分享页不能被搜索引擎收，也不该把 token 泄给第三方
    call.response.header("Referrer-Policy", "no-referrer")
    call.response.header("X-Robots-Tag", "noindex, nofollow")
    val content = runCatching { Shares.content(row) }.getOrElse {
        call.respondText(gonePage("读取内容失败：${it.message}"), ContentType.Text.Html, HttpStatusCode.InternalServerError)
        return
    }
    Shares.touch(row)
    call.respondText(shareHtml(content, row), ContentType.Text.Html)
}

// ------------------------------------------------------------------ 渲染

private fun esc(s: String?): String = (s ?: "")
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\"", "&quot;")

private fun mmss(ms: Long): String = "%d:%02d".format(ms / 60000, (ms % 60000) / 1000)

/** startAt 可能是完整 ISO 时间，也可能只有 HH:mm；两种都要取到「时:分」。 */
private fun hhmm(startAt: String?): String? {
    val v = startAt?.trim().orEmpty()
    if (v.isBlank()) return null
    val t = if (v.contains('T')) v.substringAfter('T') else v
    return t.take(5).takeIf { it.length == 5 && it[2] == ':' }
}

private fun shareHtml(c: ShareContent, row: Shares.Row): String {
    // 家长按时间顺序读：第 1 节在最前，而不是最新的一节在最前
    val dayGroups = c.lessons.sortedWith(compareBy({ it.date }, { it.period })).groupBy { it.date }
    val lessonsHtml = if (dayGroups.isEmpty()) {
        """<p class="muted">这段时间没有课堂记录。</p>"""
    } else dayGroups.entries.joinToString("") { (date, list) ->
        val head = if (row.scope == "day") "" else """<h3 class="day">${esc(date)}</h3>"""
        head + list.joinToString("") { l ->
            val marks = l.marks.filter { it.text?.isNotBlank() == true }
            val marksHtml = if (marks.isEmpty()) "" else
                """<ul class="marks">${marks.joinToString("") { m ->
                    """<li><span class="tag">${esc(kindLabel(m.kind))}</span>${esc(m.text)}</li>"""
                }}</ul>"""
            val transcript = l.transcript?.takeIf { it.isNotEmpty() }?.let { segs ->
                """<details class="tr"><summary>完整实录（${segs.size} 段）</summary>${
                    segs.joinToString("") { s -> """<p class="seg"><span class="t">${mmss(s.atMs)}</span>${esc(s.text)}</p>""" }
                }</details>"""
            } ?: ""
            """
            <article class="lesson">
              <div class="lh"><span class="sub">${esc(l.subject)}</span><span class="meta">第 ${l.period} 节${hhmm(l.startAt)?.let { " · $it" } ?: ""}</span></div>
              <div class="body">${summaryHtml(l.summary)}</div>
              $marksHtml
              $transcript
            </article>
            """
        }
    }

    val hwHtml = if (c.assignments.isEmpty()) "" else """
        <section class="hw">
          <h2>作业</h2>
          <ul>${c.assignments.joinToString("") { a ->
        val due = a.dueDate?.let { """<span class="due">${esc(it)}</span>""" } ?: ""
        """<li>$due<span class="s">${esc(a.subject)}</span>${esc(a.text)}</li>"""
    }}</ul>
        </section>
    """

    val range = if (c.from == c.to) c.from else "${c.from} 至 ${c.to}"
    val expires = row.expiresAt?.let { """<p class="fine">此链接有效期至 ${esc(it)}</p>""" } ?: ""

    return """
<!doctype html>
<html lang="zh-CN"><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="robots" content="noindex,nofollow">
<title>${esc(c.title)} · ${esc(c.className)}</title>
<style>
  :root{--ink:#23272b;--muted:#6b7280;--line:#e5e7eb;--bg:#fbfaf8;--accent:#2f6b52}
  *{box-sizing:border-box}
  body{margin:0;background:var(--bg);color:var(--ink);font:16px/1.75 -apple-system,BlinkMacSystemFont,"PingFang SC","Noto Sans SC",system-ui,sans-serif}
  .wrap{max-width:720px;margin:0 auto;padding:22px 18px 60px}
  header{border-bottom:1px solid var(--line);padding-bottom:14px;margin-bottom:6px}
  h1{font-size:20px;margin:0 0 4px;letter-spacing:-.2px}
  .sub-line{color:var(--muted);font-size:13px}
  h2{font-size:15px;margin:26px 0 8px;color:var(--muted);font-weight:600}
  h3.day{font-size:13px;color:var(--muted);font-weight:600;margin:26px 0 4px}
  article.lesson{border-bottom:1px solid var(--line);padding:16px 0}
  article.lesson:last-child{border-bottom:0}
  .lh{display:flex;align-items:baseline;gap:8px;margin-bottom:6px}
  .sub{font-weight:650;font-size:16px}
  .meta{color:var(--muted);font-size:12.5px}
  .body{white-space:pre-wrap;font-size:15.5px}
  .body:empty::before{content:"这节课没有生成摘要";color:var(--muted);font-size:14px}
  .marks{list-style:none;padding:0;margin:10px 0 0}
  .marks li{font-size:14.5px;padding:5px 0 5px 0;color:#3d4348}
  .tag{display:inline-block;font-size:11.5px;background:#e8f0eb;color:var(--accent);border-radius:5px;padding:1px 6px;margin-right:7px;vertical-align:1px}
  .hw{background:#fff;border:1px solid var(--line);border-radius:12px;padding:4px 16px 12px;margin-top:26px}
  .hw ul{margin:0;padding-left:0;list-style:none}
  .hw li{padding:8px 0;border-bottom:1px dashed var(--line);font-size:15px}
  .hw li:last-child{border-bottom:0}
  .due{font-size:11.5px;background:#fdf2e3;color:#a06a20;border-radius:5px;padding:1px 6px;margin-right:7px}
  .s{color:var(--muted);font-size:12.5px;margin-right:7px}
  details.tr{margin-top:12px;font-size:14.5px}
  details.tr summary{cursor:pointer;color:var(--accent);font-size:13.5px}
  .seg{margin:7px 0;color:#3d4348}
  .seg .t{color:#a9a49a;font-size:11.5px;font-variant-numeric:tabular-nums;margin-right:8px}
  .muted{color:var(--muted)}
  footer{margin-top:36px;border-top:1px solid var(--line);padding-top:14px;color:#a9a49a;font-size:12px}
  .fine{margin:4px 0}
  @media (prefers-color-scheme:dark){
    :root{--ink:#e6e4e0;--muted:#9aa0a6;--line:#33373b;--bg:#17191b;--accent:#7cc4a3}
    .hw{background:#1e2124}
    .tag{background:#243029}
    .seg,.marks li{color:#c6c3bd}
  }
</style>
</head><body><div class="wrap">
<header>
  <h1>${esc(c.title)}</h1>
  <div class="sub-line">${esc(c.className)} · ${esc(range)}</div>
</header>
<h2>课堂记录</h2>
$lessonsHtml
$hwHtml
<footer>
  <p class="fine">由 LuminClass 生成，仅供查看，请勿转发。</p>
  $expires
</footer>
</div></body></html>
"""
}

private fun summaryHtml(text: String?): String {
    val t = text?.trim().orEmpty()
    if (t.isEmpty()) return ""
    // 摘要里可能带 Markdown 标题，去掉井号避免露出符号
    return t.lines().joinToString("\n") { it.removePrefix("### ").removePrefix("## ").removePrefix("# ") }
        .let { esc(it) }
}

private fun kindLabel(kind: String): String = when (kind) {
    "star", "important" -> "重点"
    "question" -> "疑问"
    "note" -> "备注"
    else -> "标记"
}

private fun passwordPage(token: String, error: String?): String = """
<!doctype html><html lang="zh-CN"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex,nofollow"><title>需要口令</title>
<style>
  body{margin:0;min-height:100vh;display:grid;place-items:center;background:#fbfaf8;color:#23272b;
       font:16px/1.6 -apple-system,BlinkMacSystemFont,"PingFang SC",system-ui,sans-serif;padding:24px}
  form{width:100%;max-width:320px}
  h1{font-size:18px;margin:0 0 6px}
  p{color:#6b7280;font-size:13.5px;margin:0 0 16px}
  input{width:100%;padding:11px 13px;border:1px solid #e5e7eb;border-radius:9px;font-size:16px;background:#fff}
  button{width:100%;margin-top:10px;padding:11px;border:0;border-radius:9px;background:#2f6b52;color:#fff;font-size:15px}
  .err{color:#b4362f;font-size:13px;margin-top:10px}
  @media (prefers-color-scheme:dark){body{background:#17191b;color:#e6e4e0}input{background:#1e2124;border-color:#33373b;color:#e6e4e0}}
</style></head><body>
<form method="post" action="/s/${esc(token)}">
  <h1>这份记录需要口令</h1>
  <p>向老师索取访问口令后填入。</p>
  <input type="password" name="pwd" placeholder="访问口令" autofocus required>
  <button type="submit">查看</button>
  ${if (error != null) """<div class="err">${esc(error)}</div>""" else ""}
</form></body></html>
"""

private fun gonePage(msg: String): String = """
<!doctype html><html lang="zh-CN"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>$msg</title>
<style>body{margin:0;min-height:100vh;display:grid;place-items:center;background:#fbfaf8;color:#23272b;
font:16px/1.7 -apple-system,"PingFang SC",system-ui,sans-serif;padding:24px;text-align:center}
h1{font-size:18px;font-weight:600;margin:0 0 6px}p{color:#6b7280;font-size:14px;margin:0}</style>
</head><body><div><h1>${esc(msg)}</h1><p>请向老师确认链接是否还有效。</p></div></body></html>
"""
