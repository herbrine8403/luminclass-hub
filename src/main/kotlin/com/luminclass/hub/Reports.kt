package com.luminclass.hub

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * 日报与周报。
 *
 * 日报沿用 0.2.x 的 digests 表结构；周报用 scope=week、period_start=周一。
 * 两者都允许「没有模型」的降级：本地把各科摘要拼起来，标注 model=local。
 * 老师看到的应该是「有内容但没那么聪明」，而不是一个转圈的空壳。
 */
object Reports {

    fun list(scope: String = "day", limit: Int = 60): List<DigestDto> = Db.query(
        """
        SELECT d.id, d.scope, COALESCE(d.class_id,''), COALESCE(c.name,''), d.period_start,
               d.period_end, d.text, d.model, d.created_at
        FROM digests d LEFT JOIN classes c ON c.id = d.class_id
        WHERE d.scope = ?
        ORDER BY d.period_start DESC LIMIT ?
        """.trimIndent(), scope, limit
    ) { rs ->
        DigestDto(
            id = rs.getString(1), scope = rs.getString(2), classId = rs.getString(3),
            className = rs.getString(4), date = rs.getString(5), endDate = rs.getString(6),
            text = rs.getString(7), model = rs.getString(8), createdAt = rs.getString(9)
        )
    }

    fun get(scope: String, classId: String, start: String): DigestDto? = Db.queryOne(
        """
        SELECT d.id, d.scope, COALESCE(d.class_id,''), COALESCE(c.name,''), d.period_start,
               d.period_end, d.text, d.model, d.created_at
        FROM digests d LEFT JOIN classes c ON c.id = d.class_id
        WHERE d.scope = ? AND d.class_id = ? AND d.period_start = ?
        """.trimIndent(), scope, classId, start
    ) { rs ->
        DigestDto(
            id = rs.getString(1), scope = rs.getString(2), classId = rs.getString(3),
            className = rs.getString(4), date = rs.getString(5), endDate = rs.getString(6),
            text = rs.getString(7), model = rs.getString(8), createdAt = rs.getString(9)
        )
    }

    fun save(scope: String, classId: String, start: String, end: String, text: String, model: String): DigestDto {
        val now = Instant.now().toString()
        Db.tx { c ->
            c.prepareStatement("DELETE FROM digests WHERE scope=? AND class_id=? AND period_start=?").use { ps ->
                ps.setString(1, scope); ps.setString(2, classId); ps.setString(3, start); ps.executeUpdate()
            }
            c.prepareStatement(
                "INSERT INTO digests(id, scope, class_id, subject_id, period_start, period_end, text, model, created_at) VALUES(?,?,?,?,?,?,?,?,?)"
            ).use { ps ->
                ps.setString(1, "dg_${scope}_${classId}_$start")
                ps.setString(2, scope); ps.setString(3, classId); ps.setString(4, null)
                ps.setString(5, start); ps.setString(6, end); ps.setString(7, text)
                ps.setString(8, model); ps.setString(9, now)
                ps.executeUpdate()
            }
        }
        return DigestDto(
            id = "dg_${scope}_${classId}_$start", scope = scope, classId = classId,
            className = ClassStore.list().firstOrNull { it.id == classId }?.name ?: "",
            date = start, endDate = end, text = text, model = model, createdAt = now
        )
    }

    fun mondayOf(date: String): String {
        val d = runCatching { LocalDate.parse(date) }.getOrDefault(LocalDate.now())
        return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()
    }

    /** 本地降级也要能看：按天列出各科摘要。 */
    fun weeklyMaterial(classId: String, monday: String): Pair<List<String>, String> {
        val start = LocalDate.parse(monday)
        val days = (0..6).map { start.plusDays(it.toLong()) }
        val lines = ArrayList<String>()
        val material = StringBuilder()

        days.forEach { d ->
            val ds = d.toString()
            val lessons = LessonStore.list(from = ds, to = ds, classId = classId, limit = 30).items
            if (lessons.isEmpty()) return@forEach
            material.appendLine("### $ds")
            material.appendLine()
            lessons.forEach { l ->
                // 摘要里常带「语文第3节：」这种前缀，拼进周报会变成「语文 第3节：语文第3节：…」
                val body = l.summaryPreview
                    .removePrefix("${l.subject}第${l.period}节：")
                    .ifBlank { "（无摘要，${l.segmentCount} 段转写）" }
                material.appendLine("- ${l.subject} 第${l.period}节：$body")
                lines.add("$ds ${l.subject}：$body")
            }
            material.appendLine()
        }
        return lines to material.toString()
    }

    fun buildWeekly(classId: String, monday: String): Pair<String, String> {
        val (_, material) = weeklyMaterial(classId, monday)
        require(material.isNotBlank()) { "这一周没有课堂记录" }

        val start = LocalDate.parse(monday)
        val end = start.plusDays(6).toString()
        val className = ClassStore.list().firstOrNull { it.id == classId }?.name ?: classId

        if (!Llm.available() || Settings.get().finalDailyLimit <= 0) {
            return "（未启用模型，以下为本周各科摘要的本地汇总）\n\n$material" to "local"
        }

        val prompt = """
            你是一名中学教研助理。下面是某班一周的课堂记录（自动转写 + 单课摘要，可能有错字）。
            请输出一份周报，用 Markdown，结构固定：
            ## 本周概览（2–3 句）
            ## 学科进展（每科 1–3 条，用「- 」开头）
            ## 作业与待办（没有就写"未提及"）
            ## 下周建议（1–3 条，面向班主任）
            只依据材料，不要编造；某科没有内容就略过。
        """.trimIndent()

        val text = runCatching {
            Llm.chat(
                prompt,
                "班级：$className\n周期：$monday 至 $end\n\n$material",
                maxTokens = 1800,
                bucket = "final"
            )
        }.getOrElse {
            "（周报生成失败：${it.message}，以下是本周摘要汇总）\n\n$material"
        }

        val model = if (text.contains("生成失败")) "local" else Llm.modelName()
        return text to model
    }
}
