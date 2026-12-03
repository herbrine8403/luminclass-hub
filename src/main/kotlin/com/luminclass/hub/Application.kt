package com.luminclass.hub

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.TimeZone

private val log = LoggerFactory.getLogger("LuminClass")

private val indexHtml: String by lazy {
    Application::class.java.classLoader.getResourceAsStream("web/index.html")
        ?.bufferedReader()?.use { it.readText() }
        ?: "<!doctype html><meta charset=utf-8><h1>web/index.html 缺失</h1><p>前端还没构建，或者打包时没带上 resources/web。</p>"
}

fun main() {
    // 手机上的 PRoot 经常没有 /etc/localtime；日期差一天是最难查的那类 bug
    TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))

    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0", module = Application::module).start(wait = true)
}

fun Application.module() {
    install(ContentNegotiation) {
        json(Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        })
    }

    Db.init()

    val imported = runCatching { LegacyImport.runIfNeeded() }.getOrElse {
        log.warn("legacy import skipped: {}", it.message)
        0
    }
    if (imported > 0) log.info("已从旧 JSON 目录导入 {} 节课", imported)

    Auth.bootstrap()?.let { plain ->
        log.warn("==================================================")
        log.warn("  首次启动，管理员密码：{}", plain)
        log.warn("  打开网页用它登录，并立刻在设置里改掉")
        log.warn("==================================================")
    }

    JobHandlers.registerAll()
    Jobs.start()

    apiRoutes()
    routing { v2Routes() }
    // 分享页必须在通配兜底之前注册，否则 /s/xxx 会被前端路由抢走
    routing { shareRoutes() }

    routing {
        get("/health") {
            call.respond(
                HealthResponse(
                    ok = true,
                    service = "luminclass-hub",
                    version = BuildInfo.VERSION,
                    time = Instant.now().toString(),
                    lessons = Store.lessonCount(),
                    llm = Llm.available(),
                    model = Llm.modelName(),
                    dbKb = Db.sizeKb(),
                    jobs = Jobs.queuedCount()
                )
            )
        }

        // 静态资源必须用精确前缀单独处理。
        // 之前用 staticResources + 通配兜底，结果 /assets/index.js 被兜底路由抢走，
        // 浏览器拿到一段 HTML 去当 JS 执行，页面直接白屏。
        get("/assets/{...}") {
            serveAsset(call)
        }

        get("/") {
            call.respondText(indexHtml, ContentType.Text.Html)
        }

        // 其余路径：没有扩展名的交给前端路由，有扩展名的就是真 404
        get("{...}") {
            val path = call.request.local.uri
            if (path.startsWith("/api/")) {
                call.respond(HttpStatusCode.NotFound, ApiError(code = "not_found", message = "接口不存在"))
                return@get
            }
            if (path.substringAfterLast('/').contains('.')) {
                call.respond(HttpStatusCode.NotFound, "Not Found")
                return@get
            }
            call.respondText(indexHtml, ContentType.Text.Html)
        }
    }

    log.info("LuminClass Hub {} 已启动，数据目录 {}", BuildInfo.VERSION, Store.root.absolutePath)
}

private suspend fun serveAsset(call: io.ktor.server.application.ApplicationCall) {
    val uri = call.request.local.uri.removePrefix("/")
    if (uri.contains("..")) {
        call.respond(HttpStatusCode.Forbidden)
        return
    }
    val stream = object {}.javaClass.classLoader.getResourceAsStream("web/$uri")
    if (stream == null) {
        call.respond(HttpStatusCode.NotFound, "Not Found")
        return
    }
    val type = when (uri.substringAfterLast('.', "")) {
        "js" -> ContentType.Application.JavaScript
        "css" -> ContentType.Text.CSS
        "png" -> ContentType.Image.PNG
        "svg" -> ContentType.Image.SVG
        "woff2" -> ContentType("font", "woff2")
        else -> ContentType.Application.OctetStream
    }
    // 文件名带内容哈希，可以放心长缓存
    call.response.header("Cache-Control", "public, max-age=31536000, immutable")
    call.respondOutputStream(type, HttpStatusCode.OK) {
        stream.use { it.copyTo(this) }
    }
}
