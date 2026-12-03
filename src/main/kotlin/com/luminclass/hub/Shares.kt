package com.luminclass.hub

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDate
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 分享链接。
 *
 * 设计上只做一件事：把「某一天的某班」或「某一周」的**摘要与作业**给出去，
 * 不给原始转写。理由很实际——转写里常有老师点名批评某个学生、
 * 或念到别的班学生姓名，这类内容一旦进入家长群就没法收回。
 * 需要完整实录时由老师自己复制，而不是由系统默认放出。
 *
 * token 用 22 位 base32（约 110 bit），不做短链——短链等于给人暴力枚举的机会。
 */
object Shares {
    private val rnd = SecureRandom()
    private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

    data class Row(
        val id: String,
        val token: String,
        val scope: String,
        val refId: String,
        val title: String,
        val expiresAt: String?,
        val passwordHash: String?,
        val includeTranscript: Boolean,
        val hits: Int,
        val createdAt: String
    )

    fun create(req: ShareRequest): ShareDto {
        val scope = when (req.scope) {
            "week", "lesson" -> req.scope
            else -> "day"
        }
        val days = req.days.coerceIn(0, 365)
        val expires = if (days <= 0) null else LocalDate.now().plusDays(days.toLong()).toString()
        val id = "sh_" + System.currentTimeMillis().toString(36) + (1..4).map { ALPHABET[rnd.nextInt(ALPHABET.length)] }.joinToString("")
        val token = (1..22).map { ALPHABET[rnd.nextInt(ALPHABET.length)] }.joinToString("")
        val hash = req.password.takeIf { it.isNotBlank() }?.let { hashPassword(it) }
        val now = Instant.now().toString()

        Db.exec(
            """INSERT INTO shares(id, token, scope, ref_id, title, expires_at, password_hash,
                                  include_transcript, hits, created_at)
               VALUES(?,?,?,?,?,?,?,?,0,?)""",
            id, token, scope, req.refId, req.title.ifBlank { defaultTitle(scope, req.refId) },
            expires, hash, if (req.includeTranscript) 1 else 0, now
        )
        Auth.audit("admin", "share.create", id)
        return ShareDto(
            id = id, token = token, scope = scope, refId = req.refId,
            title = req.title.ifBlank { defaultTitle(scope, req.refId) },
            expiresAt = expires, hasPassword = hash != null, hits = 0, createdAt = now
        )
    }

    fun list(): List<ShareDto> = Db.query(
        """SELECT id, token, scope, COALESCE(ref_id,''), COALESCE(title,''), expires_at,
                  password_hash, hits, created_at
           FROM shares ORDER BY created_at DESC"""
    ) { rs ->
        ShareDto(
            id = rs.getString(1), token = rs.getString(2), scope = rs.getString(3),
            refId = rs.getString(4), title = rs.getString(5), expiresAt = rs.getString(6),
            hasPassword = rs.getString(7) != null, hits = rs.getInt(8), createdAt = rs.getString(9)
        )
    }

    fun revoke(id: String): Boolean {
        val n = Db.exec("DELETE FROM shares WHERE id = ?", id)
        if (n > 0) Auth.audit("admin", "share.revoke", id)
        return n > 0
    }

    /** 过期、不存在都返回 null——调用方不需要区分，避免探测哪些 token 曾经存在。 */
    fun resolve(token: String?): Row? {
        if (token.isNullOrBlank()) return null
        val row = Db.queryOne(
            """SELECT id, token, scope, COALESCE(ref_id,''), COALESCE(title,''), expires_at,
                      password_hash, include_transcript, hits, created_at
               FROM shares WHERE token = ?""", token
        ) { rs ->
            Row(
                rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getInt(8) != 0, rs.getInt(9), rs.getString(10)
            )
        } ?: return null
        val exp = row.expiresAt
        if (exp != null && LocalDate.parse(exp).isBefore(LocalDate.now())) return null
        return row
    }

    fun checkPassword(row: Row, password: String?): Boolean {
        val stored = row.passwordHash ?: return true
        if (password.isNullOrBlank()) return false
        return verifyPassword(password, stored)
    }

    fun touch(row: Row) {
        runCatching {
            Db.exec(
                "UPDATE shares SET hits = hits + 1, last_hit_at = ? WHERE id = ?",
                Instant.now().toString(), row.id
            )
        }
    }

    // ---------------------------------------------------------------- 内容

    /**
     * 分享页要展示的数据。只给摘要、作业、重点标记；
     * 只有在创建链接时显式勾了「包含完整实录」才附带转写。
     */
    fun content(row: Row): ShareContent {
        val (classId, from, to) = scopeRange(row.scope, row.refId)
        val lessons = LessonStore.list(limit = 200, classId = classId, from = from, to = to).items
        val items = lessons.map { li ->
            val detail = LessonStore.detail(li.id)
            ShareLesson(
                id = li.id,
                date = li.date,
                period = li.period,
                subject = li.subject,
                startAt = li.startAt,
                summary = detail?.summary?.takeIf { it.isNotBlank() },
                marks = detail?.marks.orEmpty()
                    .filter { it.kind != "shot" }
                    .map { ShareMark(it.atMs, it.kind, it.text) },
                transcript = if (row.includeTranscript) {
                    LessonStore.segments(li.id, limit = 400).map { ShareSeg(it.startMs, it.text) }
                } else null
            )
        }
        val assignments = Assignments.list(classId, true)
            .filter { it.dueDate == null || (it.dueDate >= from && it.dueDate <= to) }
            .map { ShareAssignment(it.dueDate, it.subject, it.text, it.source) }

        return ShareContent(
            title = row.title,
            className = classNameOf(classId),
            from = from,
            to = to,
            generatedAt = Instant.now().toString(),
            lessons = items,
            assignments = assignments
        )
    }

    private fun classNameOf(classId: String): String = Db.queryOne(
        "SELECT name FROM classes WHERE id = ?", classId
    ) { it.getString(1) } ?: classId

    /** refId 形如 `classId|2026-12-03`，lesson 作用域直接是 lessonId。 */
    private fun scopeRange(scope: String, refId: String): Triple<String, String, String> {
        if (scope == "lesson") {
            val d = Db.queryOne("SELECT COALESCE(class_id,''), date FROM lessons WHERE id = ?", refId) {
                it.getString(1) to it.getString(2)
            } ?: return Triple("", "0000-01-01", "0000-01-01")
            return Triple(d.first, d.second, d.second)
        }
        val parts = refId.split("|")
        val classId = parts.getOrElse(0) { "" }
        val date = parts.getOrElse(1) { LocalDate.now().toString() }
        return if (scope == "week") {
            val start = runCatching { LocalDate.parse(date) }.getOrElse { LocalDate.now() }
            Triple(classId, start.toString(), start.plusDays(6).toString())
        } else {
            Triple(classId, date, date)
        }
    }

    private fun defaultTitle(scope: String, refId: String): String = when (scope) {
        "week" -> "一周课堂小结"
        "lesson" -> "课堂记录"
        else -> "课堂小结"
    }

    // ---------------------------------------------------------------- 口令

    private fun hashPassword(pw: String): String {
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val spec = PBEKeySpec(pw.toCharArray(), salt, 60_000, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val b64 = Base64.getEncoder()
        return "60000:${b64.encodeToString(salt)}:${b64.encodeToString(key)}"
    }

    private fun verifyPassword(pw: String, stored: String): Boolean = runCatching {
        val p = stored.split(":")
        if (p.size != 3) return false
        val salt = Base64.getDecoder().decode(p[1])
        val expect = Base64.getDecoder().decode(p[2])
        val spec = PBEKeySpec(pw.toCharArray(), salt, p[0].toInt(), expect.size * 8)
        val actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        MessageDigest.isEqual(expect, actual)
    }.getOrDefault(false)
}

@kotlinx.serialization.Serializable
data class ShareContent(
    val title: String = "",
    val className: String = "",
    val from: String = "",
    val to: String = "",
    val generatedAt: String = "",
    val lessons: List<ShareLesson> = emptyList(),
    val assignments: List<ShareAssignment> = emptyList()
)

@kotlinx.serialization.Serializable
data class ShareLesson(
    val id: String,
    val date: String = "",
    val period: Int = 0,
    val subject: String = "",
    val startAt: String? = null,
    val summary: String? = null,
    val marks: List<ShareMark> = emptyList(),
    val transcript: List<ShareSeg>? = null
)

@kotlinx.serialization.Serializable
data class ShareMark(val atMs: Long = 0, val kind: String = "", val text: String? = null)

@kotlinx.serialization.Serializable
data class ShareSeg(val atMs: Long = 0, val text: String = "")

@kotlinx.serialization.Serializable
data class ShareAssignment(val dueDate: String? = null, val subject: String = "", val text: String, val source: String = "manual")
