package com.luminclass.hub

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class JobDto(
    val id: String,
    val kind: String,
    val targetId: String? = null,
    val state: String = "queued",
    val progress: Int = 0,
    val message: String? = null,
    val error: String? = null,
    val createdAt: String = "",
    val startedAt: String? = null,
    val finishedAt: String? = null
)

/**
 * 单工作线程的任务队列。
 *
 * 手机 2 核、384 MB 堆，并发 3 个 LLM 调用只会互相抢内存和带宽。
 * 所以这里**故意串行**：一个任务跑完再跑下一个，进度通过 SSE 推给前端。
 */
object Jobs {
    private val log = LoggerFactory.getLogger(Jobs::class.java)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val handlers = ConcurrentHashMap<String, (JobDto) -> Unit>()
    private val listeners = ConcurrentHashMap<String, MutableList<(JobDto) -> Unit>>()

    @Volatile
    private var running = false

    fun register(kind: String, handler: (JobDto) -> Unit) {
        handlers[kind] = handler
    }

    fun enqueue(kind: String, targetId: String? = null, payload: String? = null): String {
        val id = "job_" + UUID.randomUUID().toString().take(8)
        Db.exec(
            "INSERT INTO jobs(id, kind, target_id, payload, state, created_at) VALUES(?,?,?,?,?,?)",
            id, kind, targetId, payload, "queued", Instant.now().toString()
        )
        return id
    }

    fun queuedCount(): Int =
        Db.queryOne("SELECT count(*) FROM jobs WHERE state IN ('queued','running')") { it.getInt(1) } ?: 0

    fun get(id: String): JobDto? = Db.queryOne(
        "SELECT id, kind, target_id, state, progress, message, error, created_at, started_at, finished_at FROM jobs WHERE id = ?",
        id
    ) { rs ->
        JobDto(
            id = rs.getString(1), kind = rs.getString(2), targetId = rs.getString(3),
            state = rs.getString(4), progress = rs.getInt(5), message = rs.getString(6),
            error = rs.getString(7), createdAt = rs.getString(8) ?: "",
            startedAt = rs.getString(9), finishedAt = rs.getString(10)
        )
    }

    fun recent(limit: Int = 20): List<JobDto> = Db.query(
        "SELECT id, kind, target_id, state, progress, message, error, created_at, started_at, finished_at FROM jobs ORDER BY created_at DESC LIMIT ?",
        limit
    ) { rs ->
        JobDto(
            id = rs.getString(1), kind = rs.getString(2), targetId = rs.getString(3),
            state = rs.getString(4), progress = rs.getInt(5), message = rs.getString(6),
            error = rs.getString(7), createdAt = rs.getString(8) ?: "",
            startedAt = rs.getString(9), finishedAt = rs.getString(10)
        )
    }

    fun update(id: String, progress: Int? = null, message: String? = null) {
        Db.exec(
            "UPDATE jobs SET progress = COALESCE(?, progress), message = COALESCE(?, message) WHERE id = ?",
            progress, message, id
        )
        get(id)?.let { publish(it) }
    }

    fun subscribe(id: String, fn: (JobDto) -> Unit) {
        listeners.getOrPut(id) { mutableListOf() }.add(fn)
    }

    fun unsubscribe(id: String, fn: (JobDto) -> Unit) {
        listeners[id]?.remove(fn)
    }

    private fun publish(job: JobDto) {
        listeners[job.id]?.toList()?.forEach { runCatching { it(job) } }
    }

    fun start() {
        if (running) return
        running = true
        Thread({
            while (running) {
                val job = runCatching { claimNext() }.getOrNull()
                if (job == null) {
                    Thread.sleep(400)
                    continue
                }
                val handler = handlers[job.kind]
                if (handler == null) {
                    Db.exec("UPDATE jobs SET state='failed', error=?, finished_at=? WHERE id=?", "未知任务类型 ${job.kind}", Instant.now().toString(), job.id)
                    continue
                }
                try {
                    handler(job)
                    Db.exec("UPDATE jobs SET state='done', progress=100, message=?, finished_at=? WHERE id=?", "完成", Instant.now().toString(), job.id)
                    get(job.id)?.let { publish(it) }
                } catch (e: Throwable) {
                    log.warn("job {} failed: {}", job.id, e.message)
                    Db.exec(
                        "UPDATE jobs SET state='failed', error=?, finished_at=? WHERE id=?",
                        (e.message ?: e::class.simpleName ?: "未知错误").take(500), Instant.now().toString(), job.id
                    )
                    get(job.id)?.let { publish(it) }
                }
            }
        }, "lc-job-worker").apply {
            isDaemon = true
            start()
        }
    }

    private fun claimNext(): JobDto? = Db.tx { c ->
        val id = c.prepareStatement(
            "SELECT id FROM jobs WHERE state='queued' ORDER BY created_at LIMIT 1"
        ).use { ps -> ps.executeQuery().use { if (it.next()) it.getString(1) else null } } ?: return@tx null

        c.prepareStatement("UPDATE jobs SET state='running', started_at=?, attempts=attempts+1 WHERE id=?").use { ps ->
            ps.setString(1, Instant.now().toString()); ps.setString(2, id); ps.executeUpdate()
        }
        get(id)
    }

    fun shutdown() {
        running = false
    }
}
