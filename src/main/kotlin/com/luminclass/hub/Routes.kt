package com.luminclass.hub

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.time.Instant
import java.time.LocalDate

/**
 * 客户端唯一会打的接口面。
 *
 * 只收文本与截图元数据；身份就是一个可选的共享密钥（`LUMINCLASS_API_KEY`）。
 * 校园网里跑的东西，别指望 OAuth——部署成本越低越可能真的被用起来。
 */
fun Application.apiRoutes() {
    val apiKey = System.getenv("LUMINCLASS_API_KEY").orEmpty()

    routing {
        route("/api") {
            post("/sessions") {
                if (!authorized(call, apiKey)) {
                    call.respond(HttpStatusCode.Unauthorized, OkResponse(false, message = "密钥错误"))
                    return@post
                }
                val record = runCatching { call.receive<LessonRecord>() }.getOrElse {
                    call.respond(HttpStatusCode.BadRequest, OkResponse(false, message = "JSON 解析失败: ${it.message}"))
                    return@post
                }
                val ok = Store.save(record)
                call.respond(
                    if (ok) OkResponse(true, record.id)
                    else OkResponse(false, message = "写入失败")
                )
            }

            get("/sessions") {
                if (!authorized(call, apiKey)) {
                    call.respond(HttpStatusCode.Unauthorized, SessionsResponse(false))
                    return@get
                }
                val date = call.request.queryParameters["date"] ?: LocalDate.now().toString()
                val classId = call.request.queryParameters["classId"]
                call.respond(SessionsResponse(true, Store.byDate(date, classId)))
            }

            get("/classes") {
                if (!authorized(call, apiKey)) {
                    call.respond(HttpStatusCode.Unauthorized, ClassesResponse(false))
                    return@get
                }
                call.respond(ClassesResponse(true, Store.classes()))
            }

            get("/summary/final") {
                val classId = call.request.queryParameters["classId"] ?: "class-7-3"
                val date = call.request.queryParameters["date"] ?: LocalDate.now().toString()
                val digest = Store.loadDigest(classId, date)
                if (digest == null) {
                    call.respond(HttpStatusCode.NotFound, OkResponse(false, message = "还没有终稿"))
                } else {
                    call.respond(digest)
                }
            }

            post("/summary/final") {
                if (!authorized(call, apiKey)) {
                    call.respond(HttpStatusCode.Unauthorized, OkResponse(false, message = "密钥错误"))
                    return@post
                }
                val req = runCatching { call.receive<DigestRequest>() }.getOrElse {
                    call.respond(HttpStatusCode.BadRequest, OkResponse(false, message = "参数错误"))
                    return@post
                }
                val lessons = Store.byDate(req.date, req.classId)
                if (lessons.isEmpty()) {
                    call.respond(OkResponse(false, message = "当天没有记录"))
                    return@post
                }
                val digest = buildDigest(req.classId, req.date, lessons)
                Store.saveDigest(digest)
                call.respond(digest)
            }

            post("/ask") {
                if (!authorized(call, apiKey)) {
                    call.respond(HttpStatusCode.Unauthorized, AskResponse(false, error = "密钥错误"))
                    return@post
                }
                val req = runCatching { call.receive<AskRequest>() }.getOrElse {
                    call.respond(HttpStatusCode.BadRequest, AskResponse(false, error = "参数错误"))
                    return@post
                }
                if (!Llm.available()) {
                    call.respond(AskResponse(false, error = "服务端未配置 DEEPSEEK_API_KEY"))
                    return@post
                }
                val context = Store.loadDigest(req.classId, req.date)?.text
                    ?: Store.byDate(req.date, req.classId).joinToString("\n\n") { r ->
                        "${r.subject}：${r.summary ?: r.segments.take(40).joinToString("") { s -> s.text }}"
                    }
                if (context.isBlank()) {
                    call.respond(AskResponse(false, error = "当天没有可用摘要"))
                    return@post
                }
                val answer = runCatching {
                    Llm.chat(
                        "你是班级学习助理。只根据给出的课堂摘要回答；信息不足就直说不知道，不要编造。",
                        "课堂摘要：\n$context\n\n问题：${req.question}",
                        maxTokens = 800,
                        bucket = "ask",
                        limit = 50
                    )
                }
                call.respond(
                    answer.fold(
                        onSuccess = { AskResponse(true, it) },
                        onFailure = { AskResponse(false, error = it.message ?: "调用失败") }
                    )
                )
            }
        }
    }
}

private fun authorized(call: ApplicationCall, apiKey: String): Boolean {
    if (apiKey.isBlank()) return true
    val given = call.request.headers["X-Api-Key"] ?: call.request.queryParameters["key"]
    return given == apiKey
}

/**
 * 全天终稿。
 *
 * 没配 DeepSeek 也要能出东西——那就本地拼接各科摘要，标注 model=local。
 * 老师看到的是「有内容但没那么聪明」，而不是一个转圈的空壳。
 */
private fun buildDigest(classId: String, date: String, lessons: List<LessonRecord>): DailyDigest {
    val className = lessons.firstOrNull()?.className.orEmpty()
    val material = lessons.joinToString("\n\n") { r ->
        val body = r.summary ?: r.segments.joinToString("") { it.text }.take(600)
        "${r.index}. ${r.subject}（${r.startAt.hhmm()}–${r.endAt?.hhmm() ?: "?"}）\n$body"
    }

    val prompt = """
        你是一名中学教务助理。下面是某班一天的课堂记录（自动语音转写 + 单课摘要，可能有错字）。
        请输出一份当天学习总结，用 Markdown，结构固定：
        ## 今日概览（2–3 句）
        ## 各科要点（每科 2–4 条，用「- 」开头）
        ## 作业与提醒（没有就写"未提及"）
        ## 建议关注（1–3 条，面向班主任）
        只依据材料，不要编造；某科内容太少就略过。
    """.trimIndent()

    val text = if (Llm.available()) {
        runCatching { Llm.chat(prompt, "班级：$className\n日期：$date\n\n$material", maxTokens = 1600) }
            .getOrElse {
                "（终稿调用失败：${it.message}，以下为各科摘要拼接）\n\n$material"
            }
    } else {
        "（服务端未配置 DEEPSEEK_API_KEY，以下为各科摘要拼接）\n\n$material"
    }

    return DailyDigest(
        classId = classId,
        className = className,
        date = date,
        text = text,
        model = Llm.modelName(),
        createdAt = Instant.now().toString()
    )
}

private fun String.hhmm(): String = if (length >= 16) substring(11, 16) else this
