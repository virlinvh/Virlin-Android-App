package com.virlin.app.platform.agent

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local state for "Connect AI agents".
 *
 * The sign-in session (tokens) is encrypted with a key that never leaves the Android Keystore,
 * and the file is excluded from backups and device transfer, so a restored or copied backup can
 * never carry a working session. Everything else here (the switch, hidden projects, last upload)
 * is plain preference data. Nothing in this file touches Room or Virlin's own data.
 */
internal class AgentSessionStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ session (encrypted)

    fun loadSession(): SupabaseAuth.Session? {
        val sealed = prefs.getString(KEY_SESSION, null) ?: return null
        return try {
            val j = JSONObject(decrypt(sealed))
            SupabaseAuth.Session(
                accessToken = j.getString("a"),
                refreshToken = j.getString("r"),
                expiresAtEpochSec = j.getLong("e"),
                userId = j.getString("u"),
                email = j.optString("m").takeIf { it.isNotBlank() },
            )
        } catch (e: Exception) {
            // A key that no longer exists (reinstall, restored backup) makes the session unreadable.
            Log.w(TAG, "stored agent session unreadable; signing out locally", e)
            clearSession()
            null
        }
    }

    fun saveSession(s: SupabaseAuth.Session) {
        val j = JSONObject().put("a", s.accessToken).put("r", s.refreshToken).put("e", s.expiresAtEpochSec)
            .put("u", s.userId).put("m", s.email ?: "")
        prefs.edit().putString(KEY_SESSION, encrypt(j.toString())).apply()
    }

    fun clearSession() {
        prefs.edit().remove(KEY_SESSION).remove(KEY_VERIFIER).apply()
    }

    /** PKCE verifier for a sign-in in progress (single use, removed after the exchange). */
    var pendingVerifier: String?
        get() = prefs.getString(KEY_VERIFIER, null)?.let { runCatching { decrypt(it) }.getOrNull() }
        set(value) {
            prefs.edit().apply { if (value == null) remove(KEY_VERIFIER) else putString(KEY_VERIFIER, encrypt(value)) }.apply()
        }

    // ------------------------------------------------------------------ plain preferences

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) { prefs.edit().putBoolean(KEY_ENABLED, value).apply() }

    var hiddenProjectIds: Set<String>
        get() = prefs.getString(KEY_HIDDEN, null)?.let { raw ->
            runCatching { JSONArray(raw).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } }.getOrNull()
        } ?: emptySet()
        set(value) { prefs.edit().putString(KEY_HIDDEN, JSONArray(value.sorted()).toString()).apply() }

    /** Stable per-install id so the server can tell this phone from a future second device. */
    val deviceKey: String
        get() = prefs.getString(KEY_DEVICE, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_DEVICE, it).apply()
        }

    var lastUploadAtMillis: Long
        get() = prefs.getLong(KEY_LAST_UPLOAD, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_UPLOAD, value).apply() }

    var controlEnabled: Boolean
        get() = prefs.getBoolean(KEY_CONTROL, true)
        set(value) { prefs.edit().putBoolean(KEY_CONTROL, value).apply() }

    var lastCommand: String?
        get() = prefs.getString(KEY_LAST_COMMAND, null)
        set(value) { prefs.edit().apply { if (value == null) remove(KEY_LAST_COMMAND) else putString(KEY_LAST_COMMAND, value.take(200)) }.apply() }

    var lastCommandAtMillis: Long
        get() = prefs.getLong(KEY_LAST_COMMAND_AT, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_COMMAND_AT, value).apply() }

    var lastError: String?
        get() = prefs.getString(KEY_LAST_ERROR, null)
        set(value) { prefs.edit().apply { if (value == null) remove(KEY_LAST_ERROR) else putString(KEY_LAST_ERROR, value) }.apply() }

    // ------------------------------------------------------------------ Keystore AES-GCM

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return enc.encodeToString(cipher.iv) + ":" + enc.encodeToString(sealed)
    }

    private fun decrypt(stored: String): String {
        val (iv, data) = stored.split(":", limit = 2).let { it[0] to it[1] }
        val dec = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, dec.decode(iv)))
        return String(cipher.doFinal(dec.decode(data)), Charsets.UTF_8)
    }

    companion object {
        /** Also named in res/xml backup and data-extraction rules; keep them in step. */
        const val PREFS = "virlin_agent_link"
        private const val TAG = "AgentSessionStore"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "virlin_agent_session_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SESSION = "session"
        private const val KEY_VERIFIER = "pkce_verifier"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_HIDDEN = "hidden_projects"
        private const val KEY_DEVICE = "device_key"
        private const val KEY_LAST_UPLOAD = "last_upload_at"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_CONTROL = "control_enabled"
        private const val KEY_LAST_COMMAND = "last_command"
        private const val KEY_LAST_COMMAND_AT = "last_command_at"
    }
}
