package com.garickbox.deepapk.api

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

object LocalAppApiConfig {
    private const val PREF = "deep2run_local_api"
    private const val KEY_ENABLED = "api_enabled"
    private const val KEY_PORT = "api_port"
    private const val KEY_TOKEN = "api_token"
    private const val DEFAULT_PORT = 8765

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .apply()
    }

    fun getPort(ctx: Context): Int =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getInt(KEY_PORT, DEFAULT_PORT)
            .coerceIn(1024, 65535)

    fun setPort(ctx: Context, port: Int) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putInt(KEY_PORT, port.coerceIn(1024, 65535))
            .apply()
    }

    fun getOrCreateToken(ctx: Context): String {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_TOKEN, null)?.trim()
        if (!existing.isNullOrBlank() && existing.length >= 32) return existing
        val fresh = generateToken()
        prefs.edit().putString(KEY_TOKEN, fresh).apply()
        return fresh
    }

    fun rotateToken(ctx: Context): String {
        val fresh = generateToken()
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY_TOKEN, fresh)
            .apply()
        return fresh
    }

    fun isValidToken(ctx: Context, presented: String?): Boolean {
        val expected = getOrCreateToken(ctx)
        val actual = presented?.trim().orEmpty()
        if (expected.isEmpty() || actual.isEmpty()) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            actual.toByteArray(Charsets.UTF_8)
        )
    }

    private fun generateToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
