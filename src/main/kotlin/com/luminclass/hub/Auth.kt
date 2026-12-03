package com.luminclass.hub

import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 单管理员认证。
 *
 * 没有用户表、没有角色：只有一个密码，登录后拿一个 HMAC 签名的 Cookie。
 * 会话无状态，重启进程不会把所有设备踢下线，也不需要清 session 表。
 */
object Auth {
    private const val ITERATIONS = 120_000
    private const val COOKIE = "lum_session"
    private const val SESSION_DAYS = 7

    val cookieName: String get() = COOKIE
    val sessionSeconds: Int get() = SESSION_DAYS * 24 * 3600

    private val rnd = SecureRandom()

    // ---------------------------------------------------------------- 密码

    fun initialized(): Boolean = Db.meta("admin_password_hash") != null

    /** 首次启动生成一个随机密码，打印到控制台；用户登录后强制改掉。 */
    fun bootstrap(): String? {
        if (initialized()) return null
        val plain = (1..8).map { "abcdefghjkmnpqrstuvwxyz23456789"[rnd.nextInt(31)] }.joinToString("")
        Db.setMeta("admin_password_hash", hash(plain))
        Db.setMeta("admin_must_change", "1")
        audit("system", "password.bootstrap", null)
        return plain
    }

    fun check(password: String): Boolean {
        val stored = Db.meta("admin_password_hash") ?: return false
        return verifyHash(password, stored)
    }

    fun setPassword(newPassword: String): Boolean {
        if (newPassword.length < 6) return false
        Db.setMeta("admin_password_hash", hash(newPassword))
        Db.setMeta("admin_must_change", "0")
        audit("admin", "password.change", null)
        return true
    }

    fun mustChange(): Boolean = Db.meta("admin_must_change") == "1"

    private fun hash(password: String): String {
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val b64 = Base64.getEncoder()
        return "$ITERATIONS:${b64.encodeToString(salt)}:${b64.encodeToString(key)}"
    }

    private fun verifyHash(password: String, stored: String): Boolean = runCatching {
        val parts = stored.split(":")
        if (parts.size != 3) return false
        val iter = parts[0].toInt()
        val salt = Base64.getDecoder().decode(parts[1])
        val expected = Base64.getDecoder().decode(parts[2])
        val spec = PBEKeySpec(password.toCharArray(), salt, iter, expected.size * 8)
        val actual = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        MessageDigest.isEqual(expected, actual)
    }.getOrDefault(false)

    // ---------------------------------------------------------------- 会话

    private val secret: String by lazy {
        Db.meta("session_secret") ?: Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(32).also { rnd.nextBytes(it) })
            .also { Db.setMeta("session_secret", it) }
    }

    fun issueSession(): String {
        val exp = Instant.now().epochSecond + sessionSeconds
        val payload = "admin.$exp"
        return "$payload.${sign(payload)}"
    }

    fun verifySession(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val parts = value.split(".")
        if (parts.size != 3) return false
        if (parts[0] != "admin") return false
        val exp = parts[1].toLongOrNull() ?: return false
        if (exp < Instant.now().epochSecond) return false
        val expect = sign("${parts[0]}.${parts[1]}")
        return constantTimeEquals(expect, parts[2])
    }

    private fun sign(payload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload.toByteArray()))
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    // ---------------------------------------------------------------- 登录限流

    private data class Attempt(var count: Int, var lockedUntil: Long)

    private val attempts = HashMap<String, Attempt>()

    /** 返回 null 表示放行，否则返回剩余锁定秒数。 */
    fun throttled(ip: String): Long? {
        synchronized(attempts) {
            val a = attempts[ip] ?: return null
            val left = a.lockedUntil - Instant.now().epochSecond
            return if (left > 0) left else null
        }
    }

    fun recordFailure(ip: String) {
        synchronized(attempts) {
            val a = attempts.getOrPut(ip) { Attempt(0, 0) }
            a.count++
            if (a.count >= 5) {
                a.lockedUntil = Instant.now().epochSecond + 600
                a.count = 0
            }
        }
    }

    fun clearFailures(ip: String) {
        synchronized(attempts) { attempts.remove(ip) }
    }

    fun audit(actor: String, action: String, target: String?, ip: String? = null) {
        runCatching {
            Db.exec(
                "INSERT INTO audit(at, actor, action, target, ip) VALUES(?,?,?,?,?)",
                Instant.now().toString(), actor, action, target, ip
            )
        }
    }
}

/**
 * 采集端凭证。
 *
 * 和人类会话分开：设备只能写 `/ingest`，读不到任何课堂内容。
 * 明文 token 只在配对时返回一次，库里存 SHA-256。
 */
object Devices {
    private val rnd = SecureRandom()

    data class DeviceInfo(val id: String, val name: String, val platform: String, val lastSeenAt: String?, val revoked: Boolean)

    fun pair(name: String, platform: String): Pair<String, String> {
        val id = "dev_" + java.util.UUID.randomUUID().toString().take(8)
        val token = "lc_" + (1..40).map { "0123456789abcdef"[rnd.nextInt(16)] }.joinToString("")
        Db.exec(
            "INSERT INTO devices(id, name, platform, token_hash, created_at) VALUES(?,?,?,?,?)",
            id, name.ifBlank { "未命名设备" }, platform, sha256(token), Instant.now().toString()
        )
        Auth.audit("admin", "device.pair", id)
        return id to token
    }

    fun verify(token: String?): String? {
        if (token.isNullOrBlank()) return null
        val row = Db.queryOne(
            "SELECT id FROM devices WHERE token_hash = ? AND revoked = 0", sha256(token)
        ) { it.getString(1) } ?: return null
        runCatching { Db.exec("UPDATE devices SET last_seen_at = ? WHERE id = ?", Instant.now().toString(), row) }
        return row
    }

    fun list(): List<DeviceInfo> = Db.query(
        "SELECT id, COALESCE(name,''), COALESCE(platform,''), last_seen_at, revoked FROM devices ORDER BY created_at DESC"
    ) { DeviceInfo(it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getInt(5) != 0) }

    fun revoke(id: String): Boolean = Db.exec("UPDATE devices SET revoked = 1 WHERE id = ?", id) > 0

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
