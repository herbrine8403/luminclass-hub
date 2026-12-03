package com.luminclass.hub

import org.slf4j.LoggerFactory

/**
 * 后台任务的具体实现。
 *
 * 任务参数用 `targetId` 传（`classId|date` 这种扁平格式），不用 JSON：
 * 这几种任务参数都只有两三个字段，序列化反而是负担。
 */
object JobHandlers {
    private val log = LoggerFactory.getLogger(JobHandlers::class.java)

    fun registerAll() {
        Jobs.register("digest") { job ->
            val parts = (job.targetId ?: "").split("|")
            require(parts.size == 2) { "任务参数不合法：需要 classId|date" }
            val classId = parts[0]
            val date = parts[1]

            Jobs.update(job.id, 10, "读取课堂记录")
            val lessons = Store.byDate(date, classId)
            require(lessons.isNotEmpty()) { "当天没有记录，无法生成" }

            Jobs.update(job.id, 35, "整理材料")
            val digest = buildDigest(classId, date, lessons)

            Jobs.update(job.id, 85, "保存")
            Reports.save("day", classId, date, date, digest.text, digest.model)
            log.info("digest generated: {} {} ({} 节)", classId, date, lessons.size)
        }

        Jobs.register("weekly") { job ->
            val parts = (job.targetId ?: "").split("|")
            require(parts.size == 2) { "任务参数不合法：需要 classId|monday" }
            val classId = parts[0]
            val monday = parts[1]

            Jobs.update(job.id, 15, "汇总本周记录")
            val (text, model) = Reports.buildWeekly(classId, monday)

            Jobs.update(job.id, 85, "保存")
            val end = java.time.LocalDate.parse(monday).plusDays(6).toString()
            Reports.save("week", classId, monday, end, text, model)
            log.info("weekly report generated: {} {}", classId, monday)
        }

        Jobs.register("assignments") { job ->
            val parts = (job.targetId ?: "").split("|")
            require(parts.size == 2) { "任务参数不合法：需要 classId|date" }
            Jobs.update(job.id, 30, "扫描课堂原话")
            val added = Assignments.extract(parts[0], parts[1])
            Jobs.update(job.id, 90, "抽出 ${added.size} 条")
        }
    }
}
