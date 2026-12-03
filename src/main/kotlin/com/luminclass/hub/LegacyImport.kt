package com.luminclass.hub

import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.File

/**
 * 把 0.2.x 的 `data/sessions/<date>/<id>.json` 一次性搬进 SQLite。
 *
 * 只搬一次（meta.legacy_imported 打标），原文件**不删不改名**：
 * 万一新库有问题，用户还能从旧目录里捞回原文。占的空间只有几十 MB。
 */
object LegacyImport {
    private val log = LoggerFactory.getLogger(LegacyImport::class.java)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun runIfNeeded(): Int {
        if (Db.meta("legacy_imported") == "1") return 0

        val root = File(Store.root, "sessions")
        if (!root.isDirectory) {
            Db.setMeta("legacy_imported", "1")
            return 0
        }

        var ok = 0
        var bad = 0
        val dirs = root.listFiles { f -> f.isDirectory } ?: emptyArray()
        dirs.forEach { day ->
            day.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.forEach { f ->
                val rec = runCatching { json.decodeFromString(LessonRecord.serializer(), f.readText()) }.getOrNull()
                if (rec == null) {
                    bad++
                    return@forEach
                }
                if (runCatching { LessonStore.ingest(rec) }.getOrDefault(false)) ok++ else bad++
            }
        }

        Db.setMeta("legacy_imported", "1")
        Db.setMeta("legacy_imported_at", java.time.Instant.now().toString())
        Db.setMeta("legacy_imported_count", ok.toString())
        log.info("legacy import done: {} ok, {} failed", ok, bad)
        return ok
    }
}
