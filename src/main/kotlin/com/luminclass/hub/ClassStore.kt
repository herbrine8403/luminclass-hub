package com.luminclass.hub

import java.sql.Connection
import java.time.Instant
import java.time.LocalDate

object ClassStore {

    fun ensure(c: Connection, id: String, name: String) {
        val now = Instant.now().toString()
        c.prepareStatement(
            """
            INSERT INTO classes(id, name, created_at) VALUES(?,?,?)
            ON CONFLICT(id) DO UPDATE SET name = CASE WHEN excluded.name <> '' THEN excluded.name ELSE classes.name END
            """.trimIndent()
        ).use { ps ->
            ps.setString(1, id)
            ps.setString(2, name.ifBlank { id })
            ps.setString(3, now)
            ps.executeUpdate()
        }
    }

    fun ensure(id: String, name: String) = Db.tx { c -> ensure(c, id, name) }

    /** 以 lessons 的实际使用情况为准，避免 classes 表里有空壳班级。 */
    fun list(): List<ClassDto> = Db.query(
        """
        SELECT l.class_id, COALESCE(c.name, ''), count(*) AS n, max(l.date) AS last,
               COALESCE(c.archived, 0)
        FROM lessons l
        LEFT JOIN classes c ON c.id = l.class_id
        WHERE l.deleted_at IS NULL
        GROUP BY l.class_id
        ORDER BY last DESC
        """.trimIndent()
    ) { rs ->
        ClassDto(
            id = rs.getString(1),
            name = rs.getString(2).ifBlank { rs.getString(1) },
            grade = null,
            lessons = rs.getInt(3),
            lastDate = rs.getString(4) ?: "",
            archived = rs.getInt(5) != 0
        )
    }

    fun rename(id: String, name: String): Boolean {
        ensure(id, name)
        return true
    }
}

object SubjectStore {

    fun idOf(name: String): String = "s" + Integer.toHexString(name.trim().hashCode())

    fun ensure(name: String): String = Db.tx { c -> ensure(c, name) }

    fun ensure(c: Connection, name: String): String {
        val n = name.trim()
        val id = idOf(n)
        c.prepareStatement("INSERT INTO subjects(id, name) VALUES(?,?) ON CONFLICT(id) DO NOTHING").use { ps ->
            ps.setString(1, id); ps.setString(2, n); ps.executeUpdate()
        }
        return id
    }

    fun nameOf(id: String?): String {
        if (id.isNullOrBlank()) return ""
        return Db.queryOne("SELECT name FROM subjects WHERE id = ?", id) { it.getString(1) } ?: ""
    }
}

object StatsStore {

    fun overview(rangeDays: Int = 7): Overview {
        val total = Db.queryOne(
            "SELECT count(*), COALESCE(sum(speech_ms),0) FROM lessons WHERE deleted_at IS NULL"
        ) { it.getInt(1) to it.getLong(2) } ?: (0 to 0L)

        val classCount = Db.queryOne(
            "SELECT count(DISTINCT class_id) FROM lessons WHERE deleted_at IS NULL"
        ) { it.getInt(1) } ?: 0

        val last = Db.queryOne("SELECT max(date) FROM lessons WHERE deleted_at IS NULL") { it.getString(1) } ?: ""

        val monday = LocalDate.now().minusDays((LocalDate.now().dayOfWeek.value - 1).toLong()).toString()
        val week = Db.queryOne(
            "SELECT count(*) FROM lessons WHERE deleted_at IS NULL AND date >= ?", monday
        ) { it.getInt(1) } ?: 0

        val subjects = Db.query(
            """
            SELECT COALESCE(s.name, '未分类'), count(*), COALESCE(sum(l.speech_ms),0)
            FROM lessons l LEFT JOIN subjects s ON s.id = l.subject_id
            WHERE l.deleted_at IS NULL
            GROUP BY l.subject_id ORDER BY 2 DESC LIMIT 8
            """.trimIndent()
        ) { SubjectSlice(it.getString(1), it.getInt(2), it.getLong(3)) }

        val from = LocalDate.now().minusDays((rangeDays - 1).toLong()).toString()
        val days = Db.query(
            """
            SELECT date, count(*), COALESCE(sum(speech_ms),0)
            FROM lessons WHERE deleted_at IS NULL AND date >= ?
            GROUP BY date ORDER BY date
            """.trimIndent(), from
        ) { DayPoint(it.getString(1), it.getInt(2), it.getLong(3)) }

        return Overview(
            lessons = total.first,
            classes = classCount,
            speechMs = total.second,
            segments = Db.segmentCount(),
            thisWeekLessons = week,
            lastDate = last,
            subjects = subjects,
            days = days,
            dbKb = Db.sizeKb()
        )
    }

    fun byClass(classId: String): ClassStats {
        val lessons = Db.queryOne(
            "SELECT count(*), COALESCE(sum(speech_ms),0) FROM lessons WHERE deleted_at IS NULL AND class_id = ?", classId
        ) { it.getInt(1) to it.getLong(2) } ?: (0 to 0L)

        val subjects = Db.query(
            """
            SELECT COALESCE(s.name, '未分类'), count(*), COALESCE(sum(l.speech_ms),0)
            FROM lessons l LEFT JOIN subjects s ON s.id = l.subject_id
            WHERE l.deleted_at IS NULL AND l.class_id = ?
            GROUP BY l.subject_id ORDER BY 2 DESC
            """.trimIndent(), classId
        ) { SubjectSlice(it.getString(1), it.getInt(2), it.getLong(3)) }

        val days = Db.query(
            """
            SELECT date, count(*), COALESCE(sum(speech_ms),0)
            FROM lessons WHERE deleted_at IS NULL AND class_id = ?
            GROUP BY date ORDER BY date DESC LIMIT 30
            """.trimIndent(), classId
        ) { DayPoint(it.getString(1), it.getInt(2), it.getLong(3)) }

        return ClassStats(
            classId = classId,
            lessons = lessons.first,
            speechMs = lessons.second,
            subjects = subjects,
            days = days.reversed()
        )
    }
}
