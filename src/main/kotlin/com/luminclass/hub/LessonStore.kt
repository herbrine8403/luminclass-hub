package com.luminclass.hub

import org.slf4j.LoggerFactory
import java.sql.Connection
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.util.Base64

/**
 * 课堂数据的读写。
 *
 * 所有列表查询都走同一个分页模型：按 (date, period, id) 倒序做 keyset 分页，
 * 不用 OFFSET——OFSSET 在深页要扫过前面所有行，而这套分页的游标就是上一页最后一条。
 */
object LessonStore {
    private val log = LoggerFactory.getLogger(LessonStore::class.java)

    // ------------------------------------------------------------------ 列表

    fun list(
        from: String? = null,
        to: String? = null,
        classId: String? = null,
        subjectId: String? = null,
        state: String? = null,
        cursor: String? = null,
        limit: Int = 20
    ): Page<LessonListItem> {
        val lim = limit.coerceIn(1, 100)
        val where = StringBuilder("WHERE l.deleted_at IS NULL")
        val args = ArrayList<Any?>()

        from?.takeIf { it.isNotBlank() }?.let { where.append(" AND l.date >= ?"); args.add(it) }
        to?.takeIf { it.isNotBlank() }?.let { where.append(" AND l.date <= ?"); args.add(it) }
        classId?.takeIf { it.isNotBlank() }?.let { where.append(" AND l.class_id = ?"); args.add(it) }
        subjectId?.takeIf { it.isNotBlank() }?.let { where.append(" AND l.subject_id = ?"); args.add(it) }
        state?.takeIf { it.isNotBlank() }?.let { where.append(" AND l.state = ?"); args.add(it) }

        decodeCursor(cursor)?.let { (d, p, id) ->
            where.append(" AND (l.date < ? OR (l.date = ? AND (l.period < ? OR (l.period = ? AND l.id < ?))))")
            args.add(d); args.add(d); args.add(p); args.add(p); args.add(id)
        }

        val sql = """
            SELECT l.id, l.date, l.class_id, l.subject_id, l.period, l.start_at, l.end_at,
                   l.state, l.speech_ms, l.summary,
                   COALESCE(c.name, '') AS class_name,
                   COALESCE(s.name, '') AS subject_name,
                   (SELECT count(*) FROM segments x WHERE x.lesson_id = l.id) AS seg_n,
                   (SELECT count(*) FROM marks m WHERE m.lesson_id = l.id) AS mark_n,
                   (SELECT count(*) FROM shots sh WHERE sh.lesson_id = l.id) AS shot_n
            FROM lessons l
            LEFT JOIN classes c ON c.id = l.class_id
            LEFT JOIN subjects s ON s.id = l.subject_id
            $where
            ORDER BY l.date DESC, l.period DESC, l.id DESC
            LIMIT ${lim + 1}
        """.trimIndent()

        // 多取一条来判断「还有没有下一页」。
        // 只按 rows.size == lim 判断会在总数正好整除时多给一个空页——
        // 前端翻到最后一页看到「暂无记录」，会以为数据丢了。
        val all = Db.query(sql, *args.toTypedArray()) { rs -> rs.toListItem() }
        val hasMore = all.size > lim
        val rows = if (hasMore) all.take(lim) else all
        log.debug("list lim={} args={} rows={} more={}", lim, args, rows.size, hasMore)

        val next = if (hasMore) rows.last().let { encodeCursor(it.date, it.period, it.id) } else null
        return Page(rows, next)
    }

    fun detail(id: String): LessonDetail? {
        val item = Db.queryOne(
            """
            SELECT l.id, l.date, l.class_id, l.subject_id, l.period, l.start_at, l.end_at,
                   l.state, l.speech_ms, l.summary,
                   COALESCE(c.name, '') AS class_name,
                   COALESCE(s.name, '') AS subject_name,
                   (SELECT count(*) FROM segments x WHERE x.lesson_id = l.id) AS seg_n,
                   (SELECT count(*) FROM marks m WHERE m.lesson_id = l.id) AS mark_n,
                   (SELECT count(*) FROM shots sh WHERE sh.lesson_id = l.id) AS shot_n
            FROM lessons l
            LEFT JOIN classes c ON c.id = l.class_id
            LEFT JOIN subjects s ON s.id = l.subject_id
            WHERE l.id = ? AND l.deleted_at IS NULL
            """.trimIndent(), id
        ) { it.toListItem() } ?: return null

        val extra = Db.queryOne("SELECT summary, summary_model, note FROM lessons WHERE id = ?", id) { rs ->
            Triple(rs.getString(1), rs.getString(2), rs.getString(3))
        }

        val shots = Db.query("SELECT id, file, at_ms FROM shots WHERE lesson_id = ? ORDER BY at_ms", id) {
            ShotDto(it.getLong(1), it.getString(2), it.getLong(3))
        }
        val marks = Db.query(
            "SELECT id, lesson_id, at_ms, kind, text, created_at FROM marks WHERE lesson_id = ? ORDER BY at_ms", id
        ) { it.toMark() }

        return LessonDetail(
            item = item,
            summary = extra?.first,
            summaryModel = extra?.second,
            note = extra?.third,
            shots = shots,
            marks = marks
        )
    }

    fun segments(lessonId: String, afterSeq: Int = 0, limit: Int = 500): List<SegmentDto> {
        val lim = limit.coerceIn(1, 2000)
        return Db.query(
            """
            SELECT id, seq, start_ms, end_ms, text, speaker, edited
            FROM segments
            WHERE lesson_id = ? AND seq > ?
            ORDER BY seq
            LIMIT $lim
            """.trimIndent(), lessonId, afterSeq
        ) { rs ->
            SegmentDto(
                id = rs.getLong(1),
                seq = rs.getInt(2),
                startMs = rs.getLong(3),
                endMs = rs.getLong(4),
                text = rs.getString(5),
                speaker = rs.getString(6),
                edited = rs.getInt(7) != 0
            )
        }
    }

    fun updateSegment(id: Long, text: String): Boolean {
        val n = Db.exec("UPDATE segments SET text = ?, edited = 1 WHERE id = ?", text, id)
        return n > 0
    }

    fun updateLesson(id: String, summary: String?, note: String?, subject: String?, period: Int?): Boolean {
        val cur = detail(id) ?: return false
        val now = Instant.now().toString()
        Db.exec(
            """
            UPDATE lessons SET
              summary = COALESCE(?, summary),
              note = COALESCE(?, note),
              period = COALESCE(?, period),
              updated_at = ?
            WHERE id = ?
            """.trimIndent(),
            summary, note, period, now, id
        )
        subject?.takeIf { it.isNotBlank() }?.let { name ->
            val sid = SubjectStore.ensure(name)
            Db.exec("UPDATE lessons SET subject_id = ? WHERE id = ?", sid, id)
        }
        return true
    }

    fun softDelete(id: String): Boolean =
        Db.exec("UPDATE lessons SET deleted_at = ? WHERE id = ?", Instant.now().toString(), id) > 0

    // ------------------------------------------------------------------ 检索

    fun search(q: String, classId: String? = null, from: String? = null, to: String? = null, limit: Int = 30): List<SearchHit> {
        val term = q.trim()
        if (term.length < 2) return emptyList()
        val lim = limit.coerceIn(1, 100)

        val filters = StringBuilder(" AND l.deleted_at IS NULL")
        val args = ArrayList<Any?>()
        classId?.takeIf { it.isNotBlank() }?.let { filters.append(" AND l.class_id = ?"); args.add(it) }
        from?.takeIf { it.isNotBlank() }?.let { filters.append(" AND l.date >= ?"); args.add(it) }
        to?.takeIf { it.isNotBlank() }?.let { filters.append(" AND l.date <= ?"); args.add(it) }

        // trigram 要求 ≥3 字符；2 字中文（「浮力」这类高频词）只能回退 LIKE
        return if (term.length >= 3) {
            val match = "\"" + term.replace("\"", "\"\"") + "\""
            val sql = """
                SELECT s.id, s.lesson_id, s.seq, s.start_ms, s.text, l.date,
                       COALESCE(c.name, ''), COALESCE(sub.name, '')
                FROM segments_fts f
                JOIN segments s ON s.id = f.rowid
                JOIN lessons l ON l.id = s.lesson_id
                LEFT JOIN classes c ON c.id = l.class_id
                LEFT JOIN subjects sub ON sub.id = l.subject_id
                WHERE segments_fts MATCH ? $filters
                ORDER BY l.date DESC, s.start_ms
                LIMIT $lim
            """.trimIndent()
            Db.query(sql, match, *args.toTypedArray()) { it.toSearchHit() }
        } else {
            val sql = """
                SELECT s.id, s.lesson_id, s.seq, s.start_ms, s.text, l.date,
                       COALESCE(c.name, ''), COALESCE(sub.name, '')
                FROM segments s
                JOIN lessons l ON l.id = s.lesson_id
                LEFT JOIN classes c ON c.id = l.class_id
                LEFT JOIN subjects sub ON sub.id = l.subject_id
                WHERE s.text LIKE ? $filters
                ORDER BY l.date DESC, s.start_ms
                LIMIT $lim
            """.trimIndent()
            Db.query(sql, "%$term%", *args.toTypedArray()) { it.toSearchHit() }
        }
    }

    // ------------------------------------------------------------------ 写入

    /** 幂等：同一个 lessonId 重复上报会整条替换，而不是追加出两份。 */
    fun ingest(rec: LessonRecord): Boolean = Db.tx { c ->
        val now = Instant.now().toString()
        val date = rec.date.ifBlank { LocalDate.now().toString() }
        val classId = rec.classId.ifBlank { "unknown" }

        ClassStore.ensure(c, classId, rec.className)
        val subjectId = rec.subject.takeIf { it.isNotBlank() }?.let { SubjectStore.ensure(c, it) }

        c.prepareStatement(
            """
            INSERT INTO lessons(id, class_id, subject_id, date, period, start_at, end_at, state,
                                speech_ms, summary, summary_model, note, device_id, created_at, updated_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(id) DO UPDATE SET
              class_id=excluded.class_id, subject_id=excluded.subject_id, date=excluded.date,
              period=excluded.period, start_at=excluded.start_at, end_at=excluded.end_at,
              state=excluded.state, speech_ms=excluded.speech_ms, summary=excluded.summary,
              updated_at=excluded.updated_at, deleted_at=NULL
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, rec.id)
            ps.setString(2, classId)
            ps.setString(3, subjectId)
            ps.setString(4, date)
            ps.setInt(5, rec.index)
            ps.setString(6, rec.startAt)
            ps.setString(7, rec.endAt)
            ps.setString(8, rec.state)
            ps.setLong(9, rec.speechMs)
            ps.setString(10, rec.summary)
            ps.setString(11, rec.summaryModel)
            ps.setString(12, rec.note)
            ps.setString(13, null)
            ps.setString(14, now)
            ps.setString(15, now)
            ps.executeUpdate()
        }

        // 先清后插：转写可能被客户端重传（补传、重试），叠加会导致全文重复
        c.prepareStatement("DELETE FROM segments WHERE lesson_id = ?").use { ps ->
            ps.setString(1, rec.id); ps.executeUpdate()
        }
        c.prepareStatement("INSERT INTO segments(lesson_id, seq, start_ms, end_ms, text, edited) VALUES(?,?,?,?,?,0)").use { ps ->
            rec.segments.forEachIndexed { i, seg ->
                ps.setString(1, rec.id)
                ps.setInt(2, i + 1)
                ps.setLong(3, seg.startMs)
                ps.setLong(4, seg.endMs)
                ps.setString(5, seg.text)
                ps.addBatch()
            }
            if (rec.segments.isNotEmpty()) ps.executeBatch()
        }

        c.prepareStatement("DELETE FROM shots WHERE lesson_id = ?").use { ps ->
            ps.setString(1, rec.id); ps.executeUpdate()
        }
        c.prepareStatement("INSERT INTO shots(lesson_id, file, at_ms, hash) VALUES(?,?,?,?) ON CONFLICT DO NOTHING").use { ps ->
            rec.shots.forEach { shot ->
                ps.setString(1, rec.id)
                ps.setString(2, shot.file)
                ps.setLong(3, shot.atMs)
                ps.setString(4, shot.hash)
                ps.addBatch()
            }
            if (rec.shots.isNotEmpty()) ps.executeBatch()
        }
        true
    }

    // ------------------------------------------------------------------ 标记

    fun marks(lessonId: String? = null, kind: String? = null): List<MarkDto> {
        val where = StringBuilder("WHERE 1=1")
        val args = ArrayList<Any?>()
        lessonId?.takeIf { it.isNotBlank() }?.let { where.append(" AND lesson_id = ?"); args.add(it) }
        kind?.takeIf { it.isNotBlank() }?.let { where.append(" AND kind = ?"); args.add(it) }
        return Db.query(
            "SELECT id, lesson_id, at_ms, kind, text, created_at FROM marks $where ORDER BY created_at DESC",
            *args.toTypedArray()
        ) { it.toMark() }
    }

    fun addMark(lessonId: String, atMs: Long, kind: String, text: String?): MarkDto {
        val id = "mk_" + java.util.UUID.randomUUID().toString().take(8)
        val now = Instant.now().toString()
        Db.exec(
            "INSERT INTO marks(id, lesson_id, at_ms, kind, text, created_at) VALUES(?,?,?,?,?,?)",
            id, lessonId, atMs, kind, text, now
        )
        return MarkDto(id, lessonId, atMs, kind, text, now)
    }

    fun deleteMark(id: String): Boolean = Db.exec("DELETE FROM marks WHERE id = ?", id) > 0

    // ------------------------------------------------------------------ 映射

    private fun ResultSet.toListItem(): LessonListItem {
        val summary = getString("summary").orEmpty()
        return LessonListItem(
            id = getString("id"),
            date = getString("date"),
            classId = getString("class_id"),
            className = getString("class_name").orEmpty(),
            subjectId = getString("subject_id"),
            subject = getString("subject_name").orEmpty(),
            period = getInt("period"),
            startAt = getString("start_at").orEmpty(),
            endAt = getString("end_at"),
            state = getString("state") ?: "TRANSCRIBED",
            speechMs = getLong("speech_ms"),
            summaryPreview = summary.replace(Regex("\\s+"), " ").take(120),
            segmentCount = getInt("seg_n"),
            markCount = getInt("mark_n"),
            shotCount = getInt("shot_n")
        )
    }

    private fun ResultSet.toSearchHit() = SearchHit(
        segmentId = getLong(1),
        lessonId = getString(2),
        seq = getInt(3),
        atMs = getLong(4),
        snippet = getString(5).orEmpty(),
        date = getString(6),
        className = getString(7).orEmpty(),
        subject = getString(8).orEmpty()
    )

    private fun ResultSet.toMark() = MarkDto(
        id = getString(1),
        lessonId = getString(2),
        atMs = getLong(3),
        kind = getString(4),
        text = getString(5),
        createdAt = getString(6)
    )

    // ------------------------------------------------------------------ 游标

    private fun encodeCursor(date: String, period: Int, id: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString("$date|$period|$id".toByteArray())

    private fun decodeCursor(c: String?): Triple<String, Int, String>? {
        if (c.isNullOrBlank()) return null
        return runCatching {
            val raw = String(Base64.getUrlDecoder().decode(c))
            val parts = raw.split("|")
            Triple(parts[0], parts[1].toInt(), parts[2])
        }.getOrNull()
    }
}
