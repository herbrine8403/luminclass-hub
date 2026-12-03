package com.luminclass.hub

import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.routing.Routing
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.utils.io.toByteArray
import java.io.File
import java.time.LocalDate

/**
 * v2 接口。
 *
 * 三类主体共用一套路径，但权限完全不同：
 * - 管理员：Cookie 会话，能读写全部
 * - 采集端：Bearer token，只能 POST /ingest
 * - 分享访客：只走 `/s/{token}`，不碰 /api
 */
fun Routing.v2Routes() {
    route("/api/v2") {

        // ------------------------------------------------------------ 身份

        get("/me") {
            val admin = call.isAdmin()
            call.respond(
                MeResponse(
                    admin = admin,
                    passwordInitialized = Auth.initialized(),
                    version = BuildInfo.VERSION,
                    mustChangePassword = admin && Auth.mustChange()
                )
            )
        }

        post("/auth/login") {
            val ip = call.clientIp()
            Auth.throttled(ip)?.let { left ->
                call.fail(HttpStatusCode.TooManyRequests, "too_many_attempts", "尝试次数过多", "请 ${left} 秒后再试")
                return@post
            }
            val req = runCatching { call.receive<LoginRequest>() }.getOrNull()
            if (req == null || !Auth.check(req.password)) {
                Auth.recordFailure(ip)
                call.fail(HttpStatusCode.Unauthorized, "bad_password", "密码不对", "忘记密码：停服务后删除 data/luminclass.db 里的 admin_password_hash，或设置环境变量 LUMINCLASS_ADMIN_PASSWORD 重启")
                return@post
            }
            Auth.clearFailures(ip)
            Auth.audit("admin", "login", null, ip)
            call.response.cookies.append(sessionCookie(Auth.issueSession()))
            call.respond(LoginResponse(mustChangePassword = Auth.mustChange()))
        }

        post("/auth/logout") {
            call.response.cookies.append(sessionCookie("", maxAge = 0))
            call.respond(OkResponse(true))
        }

        post("/auth/password") {
            if (!call.guardAdmin()) return@post
            val req = runCatching { call.receive<PasswordRequest>() }.getOrNull()
            if (req == null) { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@post }
            if (!Auth.check(req.oldPassword)) {
                call.fail(HttpStatusCode.Unauthorized, "bad_password", "原密码不对")
                return@post
            }
            if (req.newPassword.length < 6) {
                call.fail(HttpStatusCode.UnprocessableEntity, "weak_password", "新密码至少 6 位")
                return@post
            }
            Auth.setPassword(req.newPassword)
            call.respond(OkResponse(true))
        }

        // ------------------------------------------------------------ 课堂

        get("/lessons") {
            if (!call.guardAdmin()) return@get
            val page = LessonStore.list(
                from = call.q("from"),
                to = call.q("to"),
                classId = call.q("classId"),
                subjectId = call.q("subjectId"),
                state = call.q("state"),
                cursor = call.q("cursor"),
                limit = call.q("limit")?.toIntOrNull() ?: 20
            )
            call.respond(page)
        }

        get("/lessons/{id}") {
            if (!call.guardAdmin()) return@get
            val id = call.parameters["id"].orEmpty()
            val detail = LessonStore.detail(id)
            if (detail == null) call.fail(HttpStatusCode.NotFound, "not_found", "这节课不存在或已删除")
            else call.respond(detail)
        }

        get("/lessons/{id}/segments") {
            if (!call.guardAdmin()) return@get
            val id = call.parameters["id"].orEmpty()
            call.respond(
                LessonStore.segments(
                    id,
                    afterSeq = call.q("afterSeq")?.toIntOrNull() ?: 0,
                    limit = call.q("limit")?.toIntOrNull() ?: 500
                )
            )
        }

        patch("/lessons/{id}") {
            if (!call.guardAdmin()) return@patch
            val id = call.parameters["id"].orEmpty()
            val patch = runCatching { call.receive<LessonPatch>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@patch }
            val ok = LessonStore.updateLesson(id, patch.summary, patch.note, patch.subject, patch.period)
            if (ok) call.respond(OkResponse(true, id)) else call.fail(HttpStatusCode.NotFound, "not_found", "课程不存在")
        }

        delete("/lessons/{id}") {
            if (!call.guardAdmin()) return@delete
            val id = call.parameters["id"].orEmpty()
            if (LessonStore.softDelete(id)) call.respond(OkResponse(true, id))
            else call.fail(HttpStatusCode.NotFound, "not_found", "课程不存在")
        }

        patch("/segments/{id}") {
            if (!call.guardAdmin()) return@patch
            val id = call.parameters["id"]?.toLongOrNull()
            if (id == null) { call.fail(HttpStatusCode.BadRequest, "bad_request", "id 不合法"); return@patch }
            val patch = runCatching { call.receive<SegmentPatch>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@patch }
            if (patch.text.isBlank()) { call.fail(HttpStatusCode.UnprocessableEntity, "empty_text", "内容不能为空"); return@patch }
            if (LessonStore.updateSegment(id, patch.text.trim())) call.respond(OkResponse(true))
            else call.fail(HttpStatusCode.NotFound, "not_found", "片段不存在")
        }

        // ------------------------------------------------------------ 检索

        get("/search") {
            if (!call.guardAdmin()) return@get
            val q = call.q("q").orEmpty()
            if (q.length < 2) {
                call.respond(Page(emptyList<SearchHit>(), null))
                return@get
            }
            val hits = LessonStore.search(q, call.q("classId"), call.q("from"), call.q("to"), call.q("limit")?.toIntOrNull() ?: 30)
            call.respond(Page(hits, null))
        }

        // ------------------------------------------------------------ 标记

        get("/marks") {
            if (!call.guardAdmin()) return@get
            call.respond(LessonStore.marks(call.q("lessonId"), call.q("kind")))
        }

        post("/marks") {
            if (!call.guardAdmin()) return@post
            val req = runCatching { call.receive<MarkRequest>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@post }
            if (LessonStore.detail(req.lessonId) == null) {
                call.fail(HttpStatusCode.NotFound, "not_found", "课程不存在")
                return@post
            }
            call.respond(LessonStore.addMark(req.lessonId, req.atMs, req.kind, req.text))
        }

        delete("/marks/{id}") {
            if (!call.guardAdmin()) return@delete
            if (LessonStore.deleteMark(call.parameters["id"].orEmpty())) call.respond(OkResponse(true))
            else call.fail(HttpStatusCode.NotFound, "not_found", "标记不存在")
        }

        // ------------------------------------------------------------ 作业

        get("/assignments") {
            if (!call.guardAdmin()) return@get
            call.respond(Assignments.list(call.q("classId"), call.q("all") != "0"))
        }

        post("/assignments") {
            if (!call.guardAdmin()) return@post
            val req = runCatching { call.receive<AssignmentRequest>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@post }
            val dto = Assignments.add(req)
            if (dto == null) call.fail(HttpStatusCode.UnprocessableEntity, "empty_text", "内容不能为空")
            else call.respond(dto)
        }

        patch("/assignments/{id}") {
            if (!call.guardAdmin()) return@patch
            val patch = runCatching { call.receive<AssignmentPatch>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@patch }
            val id = call.parameters["id"].orEmpty()
            if (patch.done != null) Assignments.setDone(id, patch.done)
            if (patch.text != null || patch.dueDate != null) Assignments.updateText(id, patch.text, patch.dueDate)
            call.respond(OkResponse(true, id))
        }

        delete("/assignments/{id}") {
            if (!call.guardAdmin()) return@delete
            if (Assignments.delete(call.parameters["id"].orEmpty())) call.respond(OkResponse(true))
            else call.fail(HttpStatusCode.NotFound, "not_found", "作业不存在")
        }

        post("/assignments/extract") {
            if (!call.guardAdmin()) return@post
            val req = runCatching { call.receive<ExtractRequest>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@post }
            if (req.classId.isBlank() || req.date.isBlank()) {
                call.fail(HttpStatusCode.UnprocessableEntity, "missing_params", "需要 classId 和 date")
                return@post
            }
            call.respond(ExtractResult(added = Assignments.extract(req.classId, req.date).size))
        }

        // ------------------------------------------------------------ 班级与统计

        get("/classes") {
            if (!call.guardAdmin()) return@get
            call.respond(ClassStore.list())
        }

        patch("/classes/{id}") {
            if (!call.guardAdmin()) return@patch
            val id = call.parameters["id"].orEmpty()
            val name = call.q("name") ?: (runCatching { call.receive<Map<String, String>>() }.getOrNull()?.get("name"))
            if (name.isNullOrBlank()) { call.fail(HttpStatusCode.BadRequest, "bad_request", "缺少 name"); return@patch }
            ClassStore.rename(id, name)
            call.respond(OkResponse(true, id))
        }

        get("/stats/overview") {
            if (!call.guardAdmin()) return@get
            call.respond(StatsStore.overview(call.q("range")?.removeSuffix("d")?.toIntOrNull() ?: 7))
        }

        get("/stats/class/{id}") {
            if (!call.guardAdmin()) return@get
            call.respond(StatsStore.byClass(call.parameters["id"].orEmpty()))
        }

        // ------------------------------------------------------------ 报告

        get("/digests") {
            if (!call.guardAdmin()) return@get
            call.respond(Reports.list(call.q("scope") ?: "day", call.q("limit")?.toIntOrNull() ?: 60))
        }

        get("/digests/{classId}/{date}") {
            if (!call.guardAdmin()) return@get
            val scope = call.q("scope") ?: "day"
            val d = Reports.get(scope, call.parameters["classId"].orEmpty(), call.parameters["date"].orEmpty())
            if (d == null) call.fail(HttpStatusCode.NotFound, "not_found", "还没有报告")
            else call.respond(d)
        }

        post("/digests") {
            if (!call.guardAdmin()) return@post
            val req = runCatching { call.receive<DigestRequestV2>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@post }
            if (req.classId.isBlank() || req.date.isBlank()) {
                call.fail(HttpStatusCode.UnprocessableEntity, "missing_params", "需要 classId 和 date")
                return@post
            }
            val weekly = req.scope == "week"
            val start = if (weekly) Reports.mondayOf(req.date) else req.date
            val jobId = if (weekly) Jobs.enqueue("weekly", "${req.classId}|$start")
            else Jobs.enqueue("digest", "${req.classId}|$start")
            call.respond(JobCreated(jobId = jobId))
        }

        get("/jobs/{id}") {
            if (!call.guardAdmin()) return@get
            val job = Jobs.get(call.parameters["id"].orEmpty())
            if (job == null) call.fail(HttpStatusCode.NotFound, "not_found", "任务不存在")
            else call.respond(job)
        }

        get("/jobs") {
            if (!call.guardAdmin()) return@get
            call.respond(Jobs.recent(call.q("limit")?.toIntOrNull() ?: 20))
        }

        // ------------------------------------------------------------ 采集端写入

        post("/ingest") {
            if (!call.guardIngest()) return@post
            val rec = runCatching { call.receive<LessonRecord>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_json", "JSON 解析失败"); return@post }
            if (rec.id.isBlank()) { call.fail(HttpStatusCode.UnprocessableEntity, "missing_id", "缺少 id"); return@post }
            if (!LessonStore.ingest(rec)) {
                call.fail(HttpStatusCode.InternalServerError, "write_failed", "写入失败")
                return@post
            }
            call.respond(IngestResult(true, rec.id))
        }

        post("/ingest/batch") {
            if (!call.guardIngest()) return@post
            val batch = runCatching { call.receive<IngestBatch>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_json", "JSON 解析失败"); return@post }
            if (batch.lessons.size > 50) {
                call.fail(HttpStatusCode.PayloadTooLarge, "too_many", "一次最多 50 条")
                return@post
            }
            var ok = 0
            val errors = ArrayList<String>()
            batch.lessons.forEach { rec ->
                if (rec.id.isBlank()) { errors.add("有一条缺少 id"); return@forEach }
                if (runCatching { LessonStore.ingest(rec) }.getOrDefault(false)) ok++
                else errors.add("${rec.id} 写入失败")
            }
            call.respond(IngestBatchResult(true, ok, batch.lessons.size - ok, errors.take(5)))
        }

        // ------------------------------------------------------------ 设备

        get("/devices") {
            if (!call.guardAdmin()) return@get
            call.respond(Devices.list().map { DeviceDto(it.id, it.name, it.platform, it.lastSeenAt, it.revoked) })
        }

        post("/devices/pair") {
            if (!call.guardAdmin()) return@post
            val req = runCatching { call.receive<PairRequest>() }.getOrNull() ?: PairRequest()
            val (id, token) = Devices.pair(req.name, req.platform)
            call.respond(
                PairResponse(
                    id = id, token = token,
                    hint = "在客户端填这个 token；它只显示这一次，丢了就重新配对"
                )
            )
        }

        post("/devices/{id}/revoke") {
            if (!call.guardAdmin()) return@post
            if (Devices.revoke(call.parameters["id"].orEmpty())) call.respond(OkResponse(true))
            else call.fail(HttpStatusCode.NotFound, "not_found", "设备不存在")
        }

        // ------------------------------------------------------------ 分享

        get("/shares") {
            if (!call.guardAdmin()) return@get
            call.respond(Shares.list())
        }

        post("/shares") {
            if (!call.guardAdmin()) return@post
            val req = runCatching { call.receive<ShareRequest>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@post }
            if (req.refId.isBlank()) {
                call.fail(HttpStatusCode.UnprocessableEntity, "missing_ref", "需要指定分享对象")
                return@post
            }
            if (req.scope == "lesson" && LessonStore.detail(req.refId) == null) {
                call.fail(HttpStatusCode.NotFound, "not_found", "这节课不存在")
                return@post
            }
            call.respond(Shares.create(req))
        }

        delete("/shares/{id}") {
            if (!call.guardAdmin()) return@delete
            if (Shares.revoke(call.parameters["id"].orEmpty())) call.respond(OkResponse(true))
            else call.fail(HttpStatusCode.NotFound, "not_found", "链接不存在")
        }

        // ------------------------------------------------------------ 问答

        post("/ask") {
            if (!call.guardAdmin()) return@post
            val req = runCatching { call.receive<AskRequestV2>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@post }
            call.respond(Rag.ask(req.question, req.classId?.takeIf { it.isNotBlank() }, req.date?.takeIf { it.isNotBlank() }))
        }

        // ------------------------------------------------------------ 设置

        get("/settings") {
            if (!call.guardAdmin()) return@get
            call.respond(currentView())
        }

        post("/settings") {
            if (!call.guardAdmin()) return@post
            val patch = runCatching { call.receive<SettingsPatch>() }.getOrNull()
                ?: run { call.fail(HttpStatusCode.BadRequest, "bad_request", "参数错误"); return@post }
            runCatching {
                Settings.patch(
                    apiKey = patch.deepseekApiKey,
                    baseUrl = patch.deepseekBaseUrl,
                    model = patch.deepseekModel,
                    finalDailyLimit = patch.finalDailyLimit,
                    askDailyLimit = patch.askDailyLimit
                )
            }.onFailure {
                call.fail(HttpStatusCode.InternalServerError, "write_failed", "写入失败：${it.message}")
                return@post
            }
            Auth.audit("admin", "settings.update", null, call.clientIp())
            call.respond(currentView())
        }

        post("/settings/test") {
            if (!call.guardAdmin()) return@post
            call.respond(Llm.probe())
        }

        // ------------------------------------------------------------ 数据

        get("/export") {
            if (!call.guardAdmin()) return@get
            val res = ExportImport.exportZip(call.q("classId"), call.q("from"), call.q("to"))
            call.respond(res)
        }

        get("/export/download") {
            if (!call.guardAdmin()) return@get
            val name = call.q("file")?.let { File(it).name } ?: ""
            val f = File(ExportImport.exportDir, name)
            if (!f.isFile) call.fail(HttpStatusCode.NotFound, "not_found", "导出文件不存在")
            else call.respondFile(f)
        }

        post("/import") {
            if (!call.guardAdmin()) return@post
            val bytes = call.receiveChannel().toByteArray()
            if (bytes.size > 200 * 1024 * 1024) {
                call.fail(HttpStatusCode.PayloadTooLarge, "too_large", "文件超过 200 MB")
                return@post
            }
            val tmp = File.createTempFile("lc-import-", ".zip")
            tmp.writeBytes(bytes)
            val res = runCatching { ExportImport.importZip(tmp) }.getOrElse {
                ImportResult(ok = false, errors = listOf(it.message ?: "导入失败"))
            }
            tmp.delete()
            call.respond(res)
        }

        post("/backup") {
            if (!call.guardAdmin()) return@post
            val stamp = LocalDate.now().toString()
            val target = File(Store.root, "backup/manual-$stamp-${System.currentTimeMillis()}.db")
            val ok = Db.backupTo(target)
            call.respond(OkResponse(ok, target.absolutePath, if (ok) "已备份" else "备份失败"))
        }

        get("/maintenance/stats") {
            if (!call.guardAdmin()) return@get
            call.respond(
                MaintenanceStats(
                    dbKb = Db.sizeKb(),
                    lessons = Store.lessonCount(),
                    segments = Db.segmentCount(),
                    jobsQueued = Jobs.queuedCount(),
                    diskFreeMb = Store.root.usableSpace / 1024 / 1024,
                    file = Db.file.absolutePath
                )
            )
        }
    }
}

// -------------------------------------------------------------------- 工具

internal fun ApplicationCall.q(name: String): String? =
    request.queryParameters[name]?.takeIf { it.isNotBlank() }

internal fun ApplicationCall.clientIp(): String =
    request.headers["X-Forwarded-For"]?.substringBefore(",")?.trim()
        ?: request.local.remoteHost

internal fun ApplicationCall.isAdmin(): Boolean =
    Auth.verifySession(request.cookies[Auth.cookieName])

internal fun ApplicationCall.bearer(): String? =
    request.headers["Authorization"]?.removePrefix("Bearer ")?.trim()?.takeIf { it.isNotBlank() }

/** 采集端：设备 token，或（兼容旧客户端）共享 Key，或管理员本人。 */
internal fun ApplicationCall.canIngest(): Boolean {
    if (Devices.verify(bearer()) != null) return true
    if (isAdmin()) return true
    val legacy = System.getenv("LUMINCLASS_API_KEY").orEmpty()
    if (legacy.isNotBlank()) {
        val given = request.headers["X-Api-Key"] ?: request.queryParameters["key"]
        return given == legacy
    }
    return false
}

internal suspend fun ApplicationCall.guardAdmin(): Boolean {
    if (isAdmin()) return true
    fail(HttpStatusCode.Unauthorized, "unauthorized", "请先登录", "打开首页输入管理员密码")
    return false
}

internal suspend fun ApplicationCall.guardIngest(): Boolean {
    if (canIngest()) return true
    fail(HttpStatusCode.Unauthorized, "unauthorized", "设备凭证无效", "在设置页重新配对，或在采集端填入正确的 token")
    return false
}

internal suspend fun ApplicationCall.fail(
    status: HttpStatusCode,
    code: String,
    message: String,
    hint: String? = null
) {
    respond(status, ApiError(code = code, message = message, hint = hint))
}

internal fun sessionCookie(value: String, maxAge: Int? = Auth.sessionSeconds): Cookie = Cookie(
    name = Auth.cookieName,
    value = value,
    maxAge = maxAge,
    path = "/",
    httpOnly = true,
    // 局域网是 http，secure 必须 false，否则浏览器根本不回传这个 Cookie。
    // 公网经 cloudflared 是 https，但服务端看到的仍是 http，所以这里不能靠协议判断。
    secure = false,
    extensions = mapOf("SameSite" to "Lax")
)
