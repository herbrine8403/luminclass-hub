package com.luminclass.hub

import org.slf4j.LoggerFactory
import org.sqlite.SQLiteConfig
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet

/**
 * SQLite 连接与迁移。
 *
 * 单连接 + 全局锁，不引连接池：这台机器是 2 核手机，SQLite 的写本来就是串行的，
 * 连接池带来的并发收益为零，却会引入 "database is locked" 和几十个线程的内存开销。
 * 所有读写在毫秒级完成，锁竞争可以忽略。
 *
 * 唯一要守的规矩：**不要在持锁期间做网络请求**（LLM 调用、SSE 推送）。
 */
object Db {
    private val log = LoggerFactory.getLogger(Db::class.java)

    val file: File by lazy { File(Store.root, "luminclass.db") }

    private var conn: Connection? = null
    private val lock = Any()

    fun init() {
        synchronized(lock) {
            if (conn != null) return
            file.parentFile?.mkdirs()
            val cfg = SQLiteConfig().apply {
                setJournalMode(SQLiteConfig.JournalMode.WAL)
                setSynchronous(SQLiteConfig.SynchronousMode.NORMAL)
                enforceForeignKeys(true)
                busyTimeout = 5000
            }
            val c = DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}", cfg.toProperties())
            conn = c
            migrate(c)
            log.info("db ready: {} ({} KB)", file.absolutePath, file.length() / 1024)
        }
    }

    private fun migrate(c: Connection) {
        c.createStatement().use { it.execute("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)") }
        var cur = metaInt(c, "schema_version") ?: 0
        Schema.migrations.forEachIndexed { idx, statements ->
            val v = idx + 1
            if (cur >= v) return@forEachIndexed
            log.info("migrating schema to v{}", v)
            c.autoCommit = false
            try {
                statements.forEach { sql -> c.createStatement().use { it.execute(sql) } }
                setMeta(c, "schema_version", v.toString())
                c.commit()
                cur = v
            } catch (e: Exception) {
                runCatching { c.rollback() }
                throw IllegalStateException("迁移到 v$v 失败: ${e.message}", e)
            } finally {
                c.autoCommit = true
            }
        }
    }

    fun <T> read(block: (Connection) -> T): T = synchronized(lock) {
        block(conn ?: error("Db 未初始化，先调用 Db.init()"))
    }

    fun <T> write(block: (Connection) -> T): T = synchronized(lock) {
        block(conn ?: error("Db 未初始化，先调用 Db.init()"))
    }

    /** 事务内执行；异常自动回滚。 */
    fun <T> tx(block: (Connection) -> T): T = synchronized(lock) {
        val c = conn ?: error("Db 未初始化")
        c.autoCommit = false
        try {
            val r = block(c)
            c.commit()
            r
        } catch (e: Throwable) {
            runCatching { c.rollback() }
            throw e
        } finally {
            c.autoCommit = true
        }
    }

    // ---------------------------------------------------------------- 工具

    fun <T> query(sql: String, vararg args: Any?, map: (ResultSet) -> T): List<T> = read { c ->
        c.prepareStatement(sql).use { ps ->
            bind(ps, args)
            ps.executeQuery().use { rs ->
                val out = ArrayList<T>()
                while (rs.next()) out.add(map(rs))
                out
            }
        }
    }

    fun <T> queryOne(sql: String, vararg args: Any?, map: (ResultSet) -> T): T? =
        query(sql, *args, map = map).firstOrNull()

    fun exec(sql: String, vararg args: Any?): Int = write { c ->
        c.prepareStatement(sql).use { ps ->
            bind(ps, args)
            ps.executeUpdate()
        }
    }

    fun execTx(sql: String, vararg args: Any?): Int = tx { c ->
        c.prepareStatement(sql).use { ps ->
            bind(ps, args)
            ps.executeUpdate()
        }
    }

    private fun bind(ps: java.sql.PreparedStatement, args: Array<out Any?>) {
        args.forEachIndexed { i, a -> ps.setObject(i + 1, a) }
    }

    fun meta(key: String): String? = queryOne("SELECT value FROM meta WHERE key = ?", key) { it.getString(1) }

    fun setMeta(key: String, value: String) {
        exec("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", key, value)
    }

    private fun metaInt(c: Connection, key: String): Int? =
        runCatching {
            c.prepareStatement("SELECT value FROM meta WHERE key = ?").use { ps ->
                ps.setString(1, key)
                ps.executeQuery().use { rs -> if (rs.next()) rs.getString(1)?.toIntOrNull() else null }
            }
        }.getOrNull()

    private fun setMeta(c: Connection, key: String, value: String) {
        c.prepareStatement("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value").use { ps ->
            ps.setString(1, key); ps.setString(2, value)
            ps.executeUpdate()
        }
    }

    /** 一致性快照。`VACUUM INTO` 是 SQLite 官方推荐的在线备份方式。 */
    fun backupTo(target: File): Boolean = runCatching {
        target.parentFile?.mkdirs()
        if (target.exists()) target.delete()
        // VACUUM INTO 的目标不能写成绑定参数，路径里的单引号需要转义
        val safe = target.absolutePath.replace("'", "''")
        read { c -> c.createStatement().use { it.execute("VACUUM INTO '$safe'") } }
        true
    }.getOrElse {
        log.warn("backup failed: {}", it.message)
        false
    }

    fun sizeKb(): Long = listOf(file, File(file.absolutePath + "-wal")).filter { it.isFile }.sumOf { it.length() / 1024 }

    fun segmentCount(): Int = queryOne("SELECT count(*) FROM segments") { it.getInt(1) } ?: 0

    fun close() {
        synchronized(lock) {
            runCatching { conn?.close() }
            conn = null
        }
    }
}
