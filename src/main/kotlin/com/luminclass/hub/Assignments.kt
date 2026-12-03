package com.luminclass.hub

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * 作业清单。
 *
 * 两来源：
 * - 老师手动补录（`source=manual`）
 * - 从课堂原话里抽（`source=rule`）：语文课说「把练习册第三页做完」，
 *   就是一条作业。规则匹配为主，宁可漏也不瞎猜——把老师在讲「昨天作业」
 *   当成今天的作业，比漏掉更让人烦。
 */
object Assignments {

    // 「复习」不算：老师十句话里有三句在说复习，全抽出来等于没抽
    private val KEYWORDS = listOf("作业", "练习册", "练习", "做完", "完成", "写完", "背诵", "预习", "默写", "订正", "检查")

    fun list(classId: String? = null, includeDone: Boolean = true): List<AssignmentDto> {
        val where = StringBuilder("WHERE 1=1")
        val args = ArrayList<Any?>()
        classId?.takeIf { it.isNotBlank() }?.let { where.append(" AND a.class_id = ?"); args.add(it) }
        if (!includeDone) where.append(" AND a.done = 0")

        return Db.query(
            """
            SELECT a.id, a.lesson_id, a.class_id, COALESCE(c.name, ''), COALESCE(s.name, ''),
                   a.due_date, a.text, a.source, a.done, a.created_at
            FROM assignments a
            LEFT JOIN classes c ON c.id = a.class_id
            LEFT JOIN lessons l ON l.id = a.lesson_id
            LEFT JOIN subjects s ON s.id = l.subject_id
            $where
            ORDER BY a.done ASC, COALESCE(a.due_date, '9999-12-31') ASC, a.created_at DESC
            """.trimIndent(), *args.toTypedArray()
        ) { rs ->
            AssignmentDto(
                id = rs.getString(1), lessonId = rs.getString(2), classId = rs.getString(3),
                className = rs.getString(4), subject = rs.getString(5), dueDate = rs.getString(6),
                text = rs.getString(7), source = rs.getString(8), done = rs.getInt(9) != 0,
                createdAt = rs.getString(10)
            )
        }
    }

    fun add(req: AssignmentRequest): AssignmentDto? {
        if (req.text.isBlank()) return null
        val id = "as_" + UUID.randomUUID().toString().take(8)
        val now = Instant.now().toString()
        Db.exec(
            "INSERT INTO assignments(id, lesson_id, class_id, subject_id, due_date, text, source, done, created_at) VALUES(?,?,?,?,?,?,?,0,?)",
            id, req.lessonId, req.classId.ifBlank { "unknown" }, null, req.dueDate, req.text.trim(), req.source, now
        )
        return list(req.classId.ifBlank { "unknown" }).firstOrNull { it.id == id }
    }

    fun setDone(id: String, done: Boolean): Boolean =
        Db.exec("UPDATE assignments SET done = ? WHERE id = ?", if (done) 1 else 0, id) > 0

    fun updateText(id: String, text: String?, due: String?): Boolean {
        if (text == null && due == null) return false
        return Db.exec(
            "UPDATE assignments SET text = COALESCE(?, text), due_date = COALESCE(?, due_date) WHERE id = ?",
            text, due, id
        ) > 0
    }

    fun delete(id: String): Boolean = Db.exec("DELETE FROM assignments WHERE id = ?", id) > 0

    /**
     * 从某班某天的转写里抽作业。
     *
     * 按句切分，命中关键词且长度合适的句子才会入选；已经有同样文字的记录直接跳过，
     * 所以同一个班同一天点两次「抽取」不会翻倍。
     */
    fun extract(classId: String, date: String): List<AssignmentDto> {
        val lessons = LessonStore.list(from = date, to = date, classId = classId, limit = 50).items
        if (lessons.isEmpty()) return emptyList()

        val existing = list(classId).map { normalize(it.text) }.toMutableSet()
        val added = ArrayList<AssignmentDto>()

        lessons.forEach { lesson ->
            val segs = LessonStore.segments(lesson.id, limit = 2000)
            segs.forEach { seg ->
                splitSentences(seg.text).forEach { sentence ->
                    val s = sentence.trim()
                    if (s.length < 6 || s.length > 90) return@forEach
                    if (KEYWORDS.none { s.contains(it) }) return@forEach
                    // 「昨天作业里有三道题错得比较多」是在讲过去，不是布置今天的
                    if (s.contains("昨天") || s.contains("上次") || s.contains("之前")) return@forEach
                    val key = normalize(s)
                    if (key in existing) return@forEach
                    existing.add(key)

                    val dto = add(
                        AssignmentRequest(
                            lessonId = lesson.id,
                            classId = classId,
                            dueDate = inferDue(s, date),
                            text = s,
                            source = "rule"
                        )
                    )
                    if (dto != null) added.add(dto)
                }
            }
        }
        Auth.audit("system", "assignments.extract", "$classId/$date")
        return added
    }

    /**
     * 去重用的归一化：去掉括号补充、标点、空白，只留前 30 字。
     * 同一句话在课堂上被重复讲两遍很常见，不该变成两条作业。
     */
    private fun normalize(s: String): String =
        s.replace(Regex("[（(].*?[)）]"), "")
            .replace(Regex("[\\s，。！？、；：\"'“”‘’]"), "")
            .take(30)

    private fun splitSentences(text: String): List<String> =
        text.split(Regex("[。！？；\\n]")).filter { it.isNotBlank() }

    private fun inferDue(sentence: String, date: String): String? {
        val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
        return when {
            sentence.contains("明天") -> d.plusDays(1).toString()
            sentence.contains("后天") -> d.plusDays(2).toString()
            sentence.contains("周一") || sentence.contains("星期一") -> nextWeekday(d, 1)
            sentence.contains("周五") || sentence.contains("星期五") -> nextWeekday(d, 5)
            else -> date
        }
    }

    private fun nextWeekday(from: LocalDate, dow: Int): String {
        var d = from.plusDays(1)
        while (d.dayOfWeek.value != dow) d = d.plusDays(1)
        return d.toString()
    }
}
