package com.luminclass.hub

import kotlinx.serialization.Serializable

@Serializable
data class TranscriptSegment(val startMs: Long = 0, val endMs: Long = 0, val text: String = "")

@Serializable
data class ShotRef(val file: String = "", val atMs: Long = 0, val hash: String = "")

@Serializable
data class LessonRecord(
    val id: String,
    val date: String,
    val classId: String,
    val className: String = "",
    val index: Int = 0,
    val subject: String = "",
    val startAt: String = "",
    val endAt: String? = null,
    val state: String = "TRANSCRIBED",
    val segments: List<TranscriptSegment> = emptyList(),
    val shots: List<ShotRef> = emptyList(),
    val summary: String? = null,
    val summaryModel: String? = null,
    val speechMs: Long = 0,
    val syncedAt: String? = null,
    val note: String? = null
)

@Serializable
data class HealthResponse(
    val ok: Boolean,
    val service: String,
    val version: String,
    val time: String,
    val lessons: Int = 0,
    val llm: Boolean = false,
    val model: String = "local",
    val dbKb: Long = 0,
    val jobs: Int = 0
)

@Serializable
data class OkResponse(val ok: Boolean = true, val id: String? = null, val message: String? = null)

@Serializable
data class SessionsResponse(val ok: Boolean = true, val lessons: List<LessonRecord> = emptyList())

@Serializable
data class ClassSummary(
    val classId: String,
    val className: String,
    val lessons: Int,
    val lastDate: String
)

@Serializable
data class ClassesResponse(val ok: Boolean = true, val classes: List<ClassSummary> = emptyList())

@Serializable
data class DailyDigest(
    val classId: String,
    val className: String,
    val date: String,
    val text: String,
    val model: String,
    val createdAt: String
)

@Serializable
data class AskRequest(val question: String, val classId: String, val date: String)

@Serializable
data class AskResponse(val ok: Boolean, val answer: String = "", val error: String? = null)

@Serializable
data class DigestRequest(val classId: String, val date: String)

/**
 * 设置页读到的内容。
 *
 * 密钥只回「配了没有 + 尾巴」，不回明文：这份响应会被任何一台能打开页面的电脑拿到，
 * 明文一发出去就等于全班办公室都拿到了 Key。要改就整段重填。
 */
@Serializable
data class SettingsView(
    val ok: Boolean = true,
    val deepseekKeySet: Boolean = false,
    val deepseekKeyHint: String = "",
    val deepseekBaseUrl: String = "",
    val deepseekModel: String = "",
    val finalDailyLimit: Int = 0,
    val askDailyLimit: Int = 0,
    /** 当前生效的模型名；没配 Key 时是 local。 */
    val modelName: String = "local",
    /** 今天已用掉的额度，页面上直接显示，省得猜「为什么今天不总结了」。 */
    val finalUsed: Int = 0,
    val askUsed: Int = 0,
    /** 配置文件路径，方便直接备份或手改。 */
    val file: String = ""
)

/**
 * 设置页提交的内容。
 *
 * 每个字段都可空，null = 不动。`deepseekApiKey` 传空串 = 清空，
 * 传 null = 保持原值——这样「不改密钥只改模型」时不用把 Key 再打一遍。
 */
@Serializable
data class SettingsPatch(
    val deepseekApiKey: String? = null,
    val deepseekBaseUrl: String? = null,
    val deepseekModel: String? = null,
    val finalDailyLimit: Int? = null,
    val askDailyLimit: Int? = null
)

@Serializable
data class ProbeResult(
    val ok: Boolean,
    val model: String = "",
    val message: String = "",
    val latencyMs: Long = 0
)
