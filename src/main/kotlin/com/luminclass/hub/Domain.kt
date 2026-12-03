package com.luminclass.hub

import kotlinx.serialization.Serializable

/**
 * v2 的传输对象。
 *
 * 与旧 [LessonRecord] 的根本区别：**列表项不含 segments**。
 * 以前一节课的所有转写都塞在一个 JSON 里，列表页要解析几十万字；
 * 现在列表只有元数据，正文按 lessonId 单独拉。
 */

@Serializable
data class Page<T>(val items: List<T> = emptyList(), val nextCursor: String? = null)

@Serializable
data class LessonListItem(
    val id: String,
    val date: String,
    val classId: String,
    val className: String = "",
    val subjectId: String? = null,
    val subject: String = "",
    val period: Int = 0,
    val startAt: String = "",
    val endAt: String? = null,
    val state: String = "TRANSCRIBED",
    val speechMs: Long = 0,
    val summaryPreview: String = "",
    val segmentCount: Int = 0,
    val markCount: Int = 0,
    val shotCount: Int = 0
)

@Serializable
data class SegmentDto(
    val id: Long,
    val seq: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
    val edited: Boolean = false
)

@Serializable
data class ShotDto(val id: Long, val file: String, val atMs: Long)

@Serializable
data class MarkDto(
    val id: String,
    val lessonId: String,
    val atMs: Long,
    val kind: String,
    val text: String? = null,
    val createdAt: String
)

@Serializable
data class LessonDetail(
    val item: LessonListItem,
    val summary: String? = null,
    val summaryModel: String? = null,
    val note: String? = null,
    val shots: List<ShotDto> = emptyList(),
    val marks: List<MarkDto> = emptyList()
)

@Serializable
data class SearchHit(
    val lessonId: String,
    val date: String,
    val className: String = "",
    val subject: String = "",
    val segmentId: Long,
    val atMs: Long,
    val snippet: String,
    val seq: Int = 0
)

@Serializable
data class ClassDto(
    val id: String,
    val name: String,
    val grade: String? = null,
    val lessons: Int = 0,
    val lastDate: String = "",
    val archived: Boolean = false
)

@Serializable
data class SubjectSlice(val name: String, val lessons: Int, val speechMs: Long)

@Serializable
data class DayPoint(val date: String, val lessons: Int, val speechMs: Long)

@Serializable
data class Overview(
    val lessons: Int = 0,
    val classes: Int = 0,
    val speechMs: Long = 0,
    val segments: Int = 0,
    val thisWeekLessons: Int = 0,
    val lastDate: String = "",
    val subjects: List<SubjectSlice> = emptyList(),
    val days: List<DayPoint> = emptyList(),
    val dbKb: Long = 0
)

@Serializable
data class ApiError(
    val ok: Boolean = false,
    val code: String,
    val message: String,
    val hint: String? = null,
    val requestId: String? = null
)

@Serializable
data class MeResponse(
    val ok: Boolean = true,
    val admin: Boolean = false,
    val passwordInitialized: Boolean = true,
    val version: String = "",
    val mustChangePassword: Boolean = false
)

@Serializable
data class LoginRequest(val password: String = "")

@Serializable
data class PasswordRequest(val oldPassword: String = "", val newPassword: String = "")

@Serializable
data class IngestResult(val ok: Boolean = true, val id: String = "", val message: String? = null)

@Serializable
data class IngestBatch(
    val lessons: List<LessonRecord> = emptyList()
)

@Serializable
data class IngestBatchResult(
    val ok: Boolean = true,
    val accepted: Int = 0,
    val rejected: Int = 0,
    val errors: List<String> = emptyList()
)

@Serializable
data class LoginResponse(
    val ok: Boolean = true,
    val mustChangePassword: Boolean = false
)

@Serializable
data class ClassStats(
    val ok: Boolean = true,
    val classId: String = "",
    val lessons: Int = 0,
    val speechMs: Long = 0,
    val subjects: List<SubjectSlice> = emptyList(),
    val days: List<DayPoint> = emptyList()
)

@Serializable
data class DeviceDto(
    val id: String,
    val name: String = "",
    val platform: String = "",
    val lastSeenAt: String? = null,
    val revoked: Boolean = false
)

@Serializable
data class PairRequest(val name: String = "", val platform: String = "")

@Serializable
data class PairResponse(val ok: Boolean = true, val id: String = "", val token: String = "", val hint: String = "")

@Serializable
data class ExportResult(val ok: Boolean = true, val file: String = "", val bytes: Long = 0, val lessons: Int = 0)

@Serializable
data class ImportResult(val ok: Boolean = true, val imported: Int = 0, val skipped: Int = 0, val errors: List<String> = emptyList())

@Serializable
data class MaintenanceStats(
    val ok: Boolean = true,
    val dbKb: Long = 0,
    val lessons: Int = 0,
    val segments: Int = 0,
    val jobsQueued: Int = 0,
    val diskFreeMb: Long = 0,
    val file: String = ""
)

@Serializable
data class SegmentPatch(val text: String = "")

@Serializable
data class LessonPatch(
    val summary: String? = null,
    val note: String? = null,
    val subject: String? = null,
    val period: Int? = null
)

@Serializable
data class MarkRequest(
    val lessonId: String = "",
    val atMs: Long = 0,
    val kind: String = "star",
    val text: String? = null
)


@Serializable
data class DigestDto(
    val id: String = "",
    val scope: String = "day",
    val classId: String = "",
    val className: String = "",
    val date: String = "",
    val endDate: String? = null,
    val text: String = "",
    val model: String = "local",
    val createdAt: String = ""
)

@Serializable
data class DigestRequestV2(
    val classId: String = "",
    val date: String = "",
    val scope: String = "day"
)

@Serializable
data class JobCreated(val ok: Boolean = true, val jobId: String = "")

@Serializable
data class AssignmentDto(
    val id: String = "",
    val lessonId: String? = null,
    val classId: String = "",
    val className: String = "",
    val subject: String = "",
    val dueDate: String? = null,
    val text: String = "",
    val source: String = "manual",
    val done: Boolean = false,
    val createdAt: String = ""
)

@Serializable
data class AssignmentRequest(
    val lessonId: String? = null,
    val classId: String = "",
    val dueDate: String? = null,
    val text: String = "",
    val source: String = "manual"
)

@Serializable
data class AssignmentPatch(val done: Boolean? = null, val text: String? = null, val dueDate: String? = null)

@Serializable
data class ExtractRequest(val classId: String = "", val date: String = "")

@Serializable
data class ExtractResult(val ok: Boolean = true, val added: Int = 0, val items: List<AssignmentDto> = emptyList())

@Serializable
data class ShareDto(
    val id: String = "",
    val token: String = "",
    val scope: String = "day",
    val refId: String = "",
    val title: String = "",
    val expiresAt: String? = null,
    val hasPassword: Boolean = false,
    val hits: Int = 0,
    val createdAt: String = ""
)

@Serializable
data class ShareRequest(
    val scope: String = "day",
    val refId: String = "",
    val title: String = "",
    val days: Int = 30,
    val password: String = "",
    /** 默认不带原始转写：里面有老师点名和其他班学生姓名，出去就收不回来。 */
    val includeTranscript: Boolean = false
)

@Serializable
data class Citation(
    val lessonId: String,
    val date: String,
    val subject: String = "",
    val atMs: Long = 0,
    val text: String = ""
)

@Serializable
data class AskRequestV2(
    val question: String = "",
    val classId: String? = null,
    val date: String? = null
)

@Serializable
data class AskResponseV2(
    val ok: Boolean = true,
    val answer: String = "",
    val citations: List<Citation> = emptyList(),
    val model: String = "local"
)
