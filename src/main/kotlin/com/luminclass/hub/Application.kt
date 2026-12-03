package com.luminclass.hub

import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.http.content.staticResources
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import java.time.Instant

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, host = "0.0.0.0", module = Application::module)
        .start(wait = true)
}

fun Application.module() {
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }

    apiRoutes()

    routing {
        get("/health") {
            call.respond(
                HealthResponse(
                    ok = true,
                    service = "luminclass-hub",
                    version = "0.2.2",
                    time = Instant.now().toString(),
                    lessons = Store.lessonCount(),
                    llm = Llm.available(),
                    model = Llm.modelName()
                )
            )
        }

        // 静态站点在 src/main/resources/web，根路径默认返回 index.html
        staticResources("/", "web")
    }
}
