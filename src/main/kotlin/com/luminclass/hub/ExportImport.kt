package com.luminclass.hub

import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 导出与导入。
 *
 * 导出的 zip 里放的是**完整 LessonRecord**（含转写与截图引用），不是数据库 dump：
 * 这样即使将来换了存储引擎，旧备份仍然能被读回来。
 *
 * 目录结构：
 * ```
 * manifest.json
 * lessons/<date>/<id>.json        ← 可回导
 * lessons/<date>/<id>.md          ← 给人看
 * summaries/<classId>/<date>.md   ← 日报
 * ```
 */
object ExportImport {

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    val exportDir: File get() = File(Store.root, "export")

    fun exportZip(classId: String? = null, from: String? = null, to: String? = null): ExportResult {
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(LocalDateTime.now())
        val target = File(exportDir, "luminclass-$stamp.zip")
        target.parentFile?.mkdirs()

        var count = 0
        val records = ArrayList<LessonRecord>()

        // 分页拉全量：一次 100 条，避免一次性把整库读进内存
        var cursor: String? = null
        do {
            val page = LessonStore.list(from = from, to = to, classId = classId, cursor = cursor, limit = 100)
            page.items.forEach { item ->
                LessonStore.detail(item.id)?.let { d ->
                    records.add(Store.load(d.item.date, d.item.id) ?: return@forEach)
                }
            }
            cursor = page.nextCursor
        } while (cursor != null && page.items.isNotEmpty())

        ZipOutputStream(target.outputStream().buffered()).use { zos ->
            val manifest: Map<String, String?> = mapOf(
                "app" to "luminclass-hub",
                "version" to BuildInfo.VERSION,
                "exportedAt" to Instant.now().toString(),
                "lessons" to records.size.toString(),
                "classId" to classId,
                "from" to from,
                "to" to to
            )
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(json.encodeToString(manifest).toByteArray())
            zos.closeEntry()

            records.forEach { rec ->
                val base = "lessons/${rec.date}/${rec.id}"
                zos.putNextEntry(ZipEntry("$base.json"))
                zos.write(json.encodeToString(LessonRecord.serializer(), rec).toByteArray())
                zos.closeEntry()

                zos.putNextEntry(ZipEntry("$base.md"))
                zos.write(toMarkdown(rec).toByteArray())
                zos.closeEntry()
                count++
            }

            // 日报一并带走
            val digests = Db.query(
                "SELECT class_id, period_start, text, model, created_at FROM digests WHERE scope='day'" +
                    (if (classId != null) " AND class_id = ?" else ""),
                *(if (classId != null) arrayOf<Any?>(classId) else emptyArray())
            ) { rs ->
                listOf(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5))
            }
            digests.forEach { row ->
                val id = row[0].orEmpty(); val date = row[1].orEmpty()
                zos.putNextEntry(ZipEntry("summaries/$id/$date.md"))
                zos.write((row[2] ?: "").toByteArray())
                zos.closeEntry()
            }
        }

        return ExportResult(file = target.absolutePath, bytes = target.length(), lessons = count)
    }

    fun importZip(file: File): ImportResult {
        if (!file.isFile) return ImportResult(ok = false, errors = listOf("文件不存在"))
        var imported = 0
        var skipped = 0
        val errors = ArrayList<String>()

        ZipFile(file).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory) continue
                if (!e.name.startsWith("lessons/") || !e.name.endsWith(".json")) continue
                val text = zip.getInputStream(e).bufferedReader().readText()
                val rec = runCatching { json.decodeFromString(LessonRecord.serializer(), text) }.getOrNull()
                if (rec == null) {
                    skipped++
                    if (errors.size < 5) errors.add("${e.name} 解析失败")
                    continue
                }
                if (LessonStore.ingest(rec)) imported++ else { skipped++; errors.add("${e.name} 写入失败") }
            }
        }
        Auth.audit("admin", "data.import", file.name)
        return ImportResult(imported = imported, skipped = skipped, errors = errors.take(5))
    }

    fun toMarkdown(rec: LessonRecord): String = buildString {
        appendLine("# ${rec.date} 第${rec.index}节 ${rec.subject}")
        appendLine()
        appendLine("- 班级：${rec.className.ifBlank { rec.classId }}")
        appendLine("- 时间：${rec.startAt.hhmm()}–${rec.endAt?.hhmm() ?: "?"}")
        appendLine("- 时长：${rec.speechMs / 60000} 分钟")
        appendLine()
        rec.summary?.let {
            appendLine("## 摘要")
            appendLine()
            appendLine(it)
            appendLine()
        }
        appendLine("## 全文")
        appendLine()
        rec.segments.forEach { s ->
            appendLine("`${s.startMs.mmss()}` ${s.text}")
            appendLine()
        }
        if (rec.shots.isNotEmpty()) {
            appendLine("## 截图")
            rec.shots.forEach { appendLine("- `${it.atMs.mmss()}` ${it.file}") }
        }
    }

    private fun String.hhmm(): String = if (length >= 16) substring(11, 16) else this
    private fun Long.mmss(): String = "%02d:%02d".format(this / 60000, (this / 1000) % 60)
}

/** 版本号只在这一处维护，`/health` 与导出清单都读它。 */
object BuildInfo {
    const val VERSION = "0.3.0"
}
