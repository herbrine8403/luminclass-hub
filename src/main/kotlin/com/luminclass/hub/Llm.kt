package com.luminclass.hub

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.LocalDate

/**
 * 服务端调用 DeepSeek。
 *
 * 只在这里配 Key：客户端永远不接触终稿模型，避免几十台教室机各自持有密钥。
 * 配额落在服务端，超了直接降级为本地拼接，不会让页面挂掉。
 */
object Llm {
    private val apiKey = System.getenv("DEEPSEEK_API_KEY").orEmpty()
    private val baseUrl = System.getenv("DEEPSEEK_BASE_URL") ?: "https://api.deepseek.com"
    private val model = System.getenv("DEEPSEEK_MODEL") ?: "deepseek-chat"
    private val dailyLimit = System.getenv("DEEPSEEK_DAILY_LIMIT")?.toIntOrNull() ?: 5

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()

    fun available(): Boolean = apiKey.isNotBlank()

    class QuotaExceeded : Exception("今日终稿调用已达上限 $dailyLimit 次")

    private fun usageFile(bucket: String) = File(Store.root, "llm-usage-$bucket.txt")

    fun usedToday(bucket: String = "final"): Int {
        val f = usageFile(bucket)
        if (!f.isFile) return 0
        val parts = f.readText().trim().split(":", limit = 2)
        return if (parts.firstOrNull() == LocalDate.now().toString()) parts.getOrNull(1)?.toIntOrNull() ?: 0 else 0
    }

    private fun consume(bucket: String, limit: Int) {
        val used = usedToday(bucket)
        if (used >= limit) throw QuotaExceeded()
        usageFile(bucket).writeText("${LocalDate.now()}:${used + 1}")
    }

    fun chat(
        system: String,
        user: String,
        maxTokens: Int = 1200,
        bucket: String = "final",
        limit: Int = dailyLimit
    ): String {
        consume(bucket, limit)
        val body = buildJsonObject {
            put("model", model)
            put("temperature", 0.3)
            put("max_tokens", maxTokens)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            })
        }.toString()

        val url = baseUrl.trimEnd('/') + "/chat/completions"
        val req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $apiKey")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()

        val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
        if (resp.statusCode() !in 200..299) {
            error("DeepSeek 返回 ${resp.statusCode()}: ${resp.body().take(300)}")
        }
        return json.parseToJsonElement(resp.body()).jsonObject["choices"]?.jsonArray
            ?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
            ?: error("响应缺少 content")
    }

    fun modelName(): String = if (available()) model else "local"
}
