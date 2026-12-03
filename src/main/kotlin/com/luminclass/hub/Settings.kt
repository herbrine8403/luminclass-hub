package com.luminclass.hub

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 服务端可改的配置。
 *
 * 原来只有环境变量，改一次 DeepSeek Key 就得 `docker restart` 或重开 ssh 会话——
 * 手机上 PRoot 里跑的那个尤其难受。现在落一份 `data/settings.json`，页面直接改。
 *
 * 环境变量只当**首次启动的初始值**：一旦文件写下去，就以文件为准。
 * 反过来（每次启动都用环境变量盖回去）会让「在页面上清空密钥」这个动作失效，
 * 用户删了以后重启又冒出来，只会以为坏了。
 */
@Serializable
data class HubSettings(
    val deepseekApiKey: String = "",
    val deepseekBaseUrl: String = "https://api.deepseek.com",
    val deepseekModel: String = "deepseek-chat",
    /** 全天终稿每天最多生成几次；0 表示只用本地拼接，不调模型。 */
    val finalDailyLimit: Int = 5,
    /** 「提问」每天最多几次。 */
    val askDailyLimit: Int = 50
) {
    fun normalized(): HubSettings = copy(
        deepseekApiKey = deepseekApiKey.trim(),
        deepseekBaseUrl = deepseekBaseUrl.trim().ifBlank { "https://api.deepseek.com" }.trimEnd('/'),
        deepseekModel = deepseekModel.trim().ifBlank { "deepseek-chat" },
        finalDailyLimit = finalDailyLimit.coerceIn(0, 1000),
        askDailyLimit = askDailyLimit.coerceIn(0, 5000)
    )

    fun limitFor(bucket: String): Int = when (bucket) {
        "final" -> finalDailyLimit
        "ask" -> askDailyLimit
        else -> 1000
    }
}

object Settings {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val file: File get() = File(Store.root, "settings.json")

    @Volatile
    private var current: HubSettings = bootstrap()

    private fun fromEnv(): HubSettings = HubSettings(
        deepseekApiKey = System.getenv("DEEPSEEK_API_KEY").orEmpty(),
        deepseekBaseUrl = System.getenv("DEEPSEEK_BASE_URL") ?: "https://api.deepseek.com",
        deepseekModel = System.getenv("DEEPSEEK_MODEL") ?: "deepseek-chat",
        finalDailyLimit = System.getenv("DEEPSEEK_DAILY_LIMIT")?.toIntOrNull() ?: 5,
        askDailyLimit = System.getenv("DEEPSEEK_ASK_LIMIT")?.toIntOrNull() ?: 50
    )

    private fun bootstrap(): HubSettings {
        if (file.isFile) {
            runCatching { json.decodeFromString<HubSettings>(file.readText()) }
                .onSuccess { return it.normalized() }
                .onFailure {
                    // 文件坏了不要静默重置：留个副本，剩下的照环境变量走
                    runCatching { file.renameTo(File(file.parentFile, "settings.broken.json")) }
                }
        }
        val seeded = fromEnv().normalized()
        runCatching { write(seeded) }
        return seeded
    }

    fun get(): HubSettings = current

    fun save(next: HubSettings): HubSettings {
        val n = next.normalized()
        write(n)
        current = n
        return n
    }

    /** 只改传进来的字段；`apiKey` 传 null 表示不动，传空串表示清空。 */
    fun patch(
        apiKey: String? = null,
        baseUrl: String? = null,
        model: String? = null,
        finalDailyLimit: Int? = null,
        askDailyLimit: Int? = null
    ): HubSettings {
        val cur = current
        return save(
            cur.copy(
                deepseekApiKey = apiKey ?: cur.deepseekApiKey,
                deepseekBaseUrl = baseUrl ?: cur.deepseekBaseUrl,
                deepseekModel = model ?: cur.deepseekModel,
                finalDailyLimit = finalDailyLimit ?: cur.finalDailyLimit,
                askDailyLimit = askDailyLimit ?: cur.askDailyLimit
            )
        )
    }

    private fun write(s: HubSettings) {
        val f = file
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(json.encodeToString(HubSettings.serializer(), s))
        // 里面有密钥，尽量只给属主读。Android/PRoot 上 chmod 可能被忽略，失败不影响使用。
        runCatching {
            f.parentFile?.let { dir ->
                val perms = java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")
                runCatching { Files.setPosixFilePermissions(tmp.toPath(), perms) }
                runCatching { Files.setPosixFilePermissions(dir.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")) }
            }
        }
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

/** 密钥在页面上只露尾巴：既确认「已经配上了」，又不把明文发给每一台打开页面的电脑。 */
fun maskKey(key: String): String {
    if (key.isBlank()) return ""
    return if (key.length <= 8) "••••" else "…" + key.takeLast(4)
}
