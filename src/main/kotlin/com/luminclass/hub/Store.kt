package com.luminclass.hub

import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate

/**
 * 文件存储。
 *
 * 一个班一天几十节课，全校也就几千条，SQLite 在这个量级上带来的是运维负担而不是收益。
 * 目录结构 `data/sessions/<date>/<id>.json` 直接可以 rsync 备份、可以直接 grep。
 */
object Store {
    val root: File = File(System.getenv("LUMINCLASS_DATA") ?: "data").absoluteFile

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    init {
        root.mkdirs()
    }

    private fun dir(date: String) = File(root, "sessions/$date").also { it.mkdirs() }

    fun save(lesson: LessonRecord): Boolean = runCatching {
        val target = File(dir(lesson.date), "${lesson.id}.json".sanitize())
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(json.encodeToString(LessonRecord.serializer(), lesson))
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        true
    }.getOrDefault(false)

    fun load(date: String, id: String): LessonRecord? {
        val f = File(dir(date), "${id}.json".sanitize())
        if (!f.isFile) return null
        return runCatching { json.decodeFromString(LessonRecord.serializer(), f.readText()) }.getOrNull()
    }

    fun byDate(date: String, classId: String? = null): List<LessonRecord> {
        val d = File(root, "sessions/$date")
        if (!d.isDirectory) return emptyList()
        return d.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.mapNotNull { runCatching { json.decodeFromString(LessonRecord.serializer(), it.readText()) }.getOrNull() }
            ?.filter { classId == null || it.classId == classId }
            ?.sortedBy { it.startAt }
            ?: emptyList()
    }

    fun classes(days: Int = 30): List<ClassSummary> {
        val cutoff = LocalDate.now().minusDays(days.toLong()).toString()
        val acc = linkedMapOf<String, ClassSummary>()
        val sessionRoot = File(root, "sessions")
        sessionRoot.listFiles { f -> f.isDirectory && f.name >= cutoff }?.forEach { day ->
            day.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.forEach { f ->
                val rec = runCatching { json.decodeFromString(LessonRecord.serializer(), f.readText()) }.getOrNull()
                    ?: return@forEach
                val prev = acc[rec.classId]
                acc[rec.classId] = if (prev == null) {
                    ClassSummary(rec.classId, rec.className, 1, rec.date)
                } else {
                    prev.copy(
                        lessons = prev.lessons + 1,
                        className = rec.className.ifBlank { prev.className },
                        lastDate = maxOf(prev.lastDate, rec.date)
                    )
                }
            }
        }
        return acc.values.sortedByDescending { it.lastDate }
    }

    fun saveDigest(digest: DailyDigest) = runCatching {
        val f = File(root, "summaries/${digest.classId}/${digest.date}.json".sanitize())
        f.parentFile.mkdirs()
        f.writeText(json.encodeToString(DailyDigest.serializer(), digest))
    }.isSuccess

    fun loadDigest(classId: String, date: String): DailyDigest? {
        val f = File(root, "summaries/$classId/$date.json".sanitize())
        if (!f.isFile) return null
        return runCatching { json.decodeFromString(DailyDigest.serializer(), f.readText()) }.getOrNull()
    }

    fun lessonCount(): Int {
        val sessionRoot = File(root, "sessions")
        return sessionRoot.listFiles { f -> f.isDirectory }
            ?.sumOf { d -> d.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.size ?: 0 }
            ?: 0
    }

    /** 防止 id 里带 `../` 写到目录外面去。 */
    private fun String.sanitize(): String = replace(Regex("[^\\w\\-.]"), "_")
}
