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
 *
 * 配置一律**每次调用时**从 [Settings] 取，不在对象初始化时快照——
 * 否则在页面上改完 Key 还得重启进程才生效，等于没做设置页。
 */
object Llm {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build()

    private val cfg: HubSettings get() = Settings.get()

    fun available(): Boolean = cfg.deepseekApiKey.isNotBlank()

    class QuotaExceeded(limit: Int) : Exception("今日调用已达上限 $limit 次")

    private fun usageFile(bucket: String) = File(Store.root, "llm-usage-$bucket.txt")

    fun usedToday(bucket: String = "final"): Int {
        val f = usageFile(bucket)
        if (!f.isFile) return 0
        val parts = f.readText().trim().split(":", limit = 2)
        return if (parts.firstOrNull() == LocalDate.now().toString()) parts.getOrNull(1)?.toIntOrNull() ?: 0 else 0
    }

    private fun consume(bucket: String, limit: Int) {
        val used = usedToday(bucket)
        if (used >= limit) throw QuotaExceeded(limit)
        usageFile(bucket).writeText("${LocalDate.now()}:${used + 1}")
    }

    /**
     * @param limit 显式上限；传 null 时按 bucket 读配置（终稿/提问各有各的额度）。
     */
    fun chat(
        system: String,
        user: String,
        maxTokens: Int = 1200,
        bucket: String = "final",
        limit: Int? = null
    ): String {
        val c = cfg
        require(c.deepseekApiKey.isNotBlank()) { "未配置 DEEPSEEK_API_KEY" }
        consume(bucket, limit ?: c.limitFor(bucket))

        val body = buildJsonObject {
            put("model", c.deepseekModel)
            put("temperature", 0.3)
            put("max_tokens", maxTokens)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            })
        }.toString()

        val url = c.deepseekBaseUrl.trimEnd('/') + "/chat/completions"
        val req = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(120))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer ${c.deepseekApiKey}")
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

    fun modelName(): String = if (available()) cfg.deepseekModel else "local"

    /**
     * 用当前配置真发一次极小的请求。
     *
     * 「保存成功」只说明写到磁盘了，说明不了 Key 对不对、模型名存不存在、
     * baseUrl 有没有写成 `.../v1/chat/completions`。所以设置页必须能真打一次。
     */
    fun probe(): ProbeResult {
        val c = cfg
        if (c.deepseekApiKey.isBlank()) return ProbeResult(false, c.deepseekModel, "还没填 API Key", 0)
        val started = System.currentTimeMillis()
        return runCatching {
            val body = buildJsonObject {
                put("model", c.deepseekModel)
                put("max_tokens", 16)
                put("messages", buildJsonArray {
                    add(buildJsonObject { put("role", "user"); put("content", "只回复两个字：可用") })
                })
            }.toString()
            val req = HttpRequest.newBuilder(URI.create(c.deepseekBaseUrl.trimEnd('/') + "/chat/completions"))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer ${c.deepseekApiKey}")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
            val resp = client.send(req, HttpResponse.BodyHandlers.ofString())
            val ms = System.currentTimeMillis() - started
            if (resp.statusCode() !in 200..299) {
                ProbeResult(false, c.deepseekModel, "HTTP ${resp.statusCode()}：${resp.body().take(200)}", ms)
            } else {
                val text = json.parseToJsonElement(resp.body()).jsonObject["choices"]?.jsonArray
                    ?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
                    ?: ""
                ProbeResult(true, c.deepseekModel, text.trim().ifBlank { "已连通" }, ms)
            }
        }.getOrElse {
            ProbeResult(false, c.deepseekModel, it.message ?: it::class.simpleName.orEmpty(), System.currentTimeMillis() - started)
        }
    }
}
