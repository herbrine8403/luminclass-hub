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
    val llm: Boolean = false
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
