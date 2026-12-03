package com.luminclass.hub

import java.io.File
import java.time.LocalDate

/**
 * 旧的 `LessonRecord` 门面，签名保持不变，内部改走 SQLite。
 *
 * 保留它的唯一理由是**兼容已经装在教室机上的 0.2.x 客户端**——它们还在打
 * `/api/sessions`，不能因为服务端重构就集体失效。新代码一律直接用 [LessonStore]。
 *
 * 注意：这里的 byDate 会为每节课回填 segments（旧协议要求整条记录完整），
 * 所以它比 v2 的列表接口慢得多。前端切到 v2 之后这条路只剩采集端在用。
 */
object Store {
    val root: File = File(System.getenv("LUMINCLASS_DATA") ?: "data").absoluteFile

    init {
        root.mkdirs()
    }

    fun save(lesson: LessonRecord): Boolean =
        runCatching { LessonStore.ingest(lesson) }.getOrDefault(false)

    fun load(date: String, id: String): LessonRecord? {
        val detail = LessonStore.detail(id) ?: return null
        return assemble(detail)
    }

    fun byDate(date: String, classId: String? = null): List<LessonRecord> =
        LessonStore.list(from = date, to = date, classId = classId, limit = 100).items.mapNotNull { item ->
            LessonStore.detail(item.id)?.let { assemble(it) }
        }

    fun classes(days: Int = 30): List<ClassSummary> {
        val cutoff = LocalDate.now().minusDays(days.toLong()).toString()
        return ClassStore.list()
            .filter { it.lastDate >= cutoff }
            .map { ClassSummary(it.id, it.name, it.lessons, it.lastDate) }
    }

    fun saveDigest(digest: DailyDigest): Boolean = runCatching {
        Db.tx { c ->
            c.prepareStatement("DELETE FROM digests WHERE scope='day' AND class_id=? AND period_start=?").use { ps ->
                ps.setString(1, digest.classId); ps.setString(2, digest.date); ps.executeUpdate()
            }
            c.prepareStatement(
                "INSERT INTO digests(id, scope, class_id, subject_id, period_start, period_end, text, model, created_at) VALUES(?,?,?,?,?,?,?,?,?)"
            ).use { ps ->
                ps.setString(1, "dg_" + digest.date + "_" + digest.classId)
                ps.setString(2, "day")
                ps.setString(3, digest.classId)
                ps.setString(4, null)
                ps.setString(5, digest.date)
                ps.setString(6, digest.date)
                ps.setString(7, digest.text)
                ps.setString(8, digest.model)
                ps.setString(9, digest.createdAt)
                ps.executeUpdate()
            }
        }
        true
    }.getOrDefault(false)

    fun loadDigest(classId: String, date: String): DailyDigest? = Db.queryOne(
        "SELECT text, model, created_at FROM digests WHERE scope='day' AND class_id=? AND period_start=?",
        classId, date
    ) { rs ->
        val className = ClassStore.list().firstOrNull { it.id == classId }?.name ?: ""
        DailyDigest(classId, className, date, rs.getString(1), rs.getString(2), rs.getString(3))
    }

    fun lessonCount(): Int = Db.queryOne("SELECT count(*) FROM lessons WHERE deleted_at IS NULL") { it.getInt(1) } ?: 0

    private fun assemble(detail: LessonDetail): LessonRecord {
        val segs = LessonStore.segments(detail.item.id, limit = 2000)
        return LessonRecord(
            id = detail.item.id,
            date = detail.item.date,
            classId = detail.item.classId,
            className = detail.item.className,
            index = detail.item.period,
            subject = detail.item.subject,
            startAt = detail.item.startAt,
            endAt = detail.item.endAt,
            state = detail.item.state,
            segments = segs.map { TranscriptSegment(it.startMs, it.endMs, it.text) },
            shots = detail.shots.map { ShotRef(it.file, it.atMs, "") },
            summary = detail.summary,
            summaryModel = detail.summaryModel,
            speechMs = detail.item.speechMs,
            syncedAt = null,
            note = detail.note
        )
    }
}
