package com.virlin.app.platform.agent

import android.net.Uri
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The Supabase project behind "Connect AI agents" (phase 1: read only).
 *
 * Only public values live here: the project address and its publishable key, which is meant to
 * ship inside apps. Row-level security on the server is what protects the data; no secret key is
 * ever in the app or the repository.
 */
object AgentCloud {
    const val SUPABASE_URL = "https://cfpxsuwkohrtzyohqkby.supabase.co"
    const val PUBLISHABLE_KEY = "sb_publishable_UygtslFk96k121ZUyCcHtg_iQi6qMZV"
    const val CALLBACK_SCHEME = "virlin"
    const val CALLBACK_HOST = "auth-callback"
    const val CALLBACK_URL = "$CALLBACK_SCHEME://$CALLBACK_HOST"
    /** The address the user pastes into Claude as a custom connector. */
    const val MCP_URL = "$SUPABASE_URL/functions/v1/mcp"

    fun isCallback(uri: Uri?): Boolean =
        uri != null && uri.scheme == CALLBACK_SCHEME && uri.host == CALLBACK_HOST
}

/** A tiny HTTPS client: the agent link needs four calls, so no extra network library is added. */
internal object AgentHttp {
    data class Response(val code: Int, val body: String) {
        val ok: Boolean get() = code in 200..299
        fun json(): JSONObject = if (body.isBlank()) JSONObject() else JSONObject(body)
    }

    suspend fun send(
        method: String,
        url: String,
        bearer: String? = null,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Response = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            useCaches = false
            setRequestProperty("apikey", AgentCloud.PUBLISHABLE_KEY)
            setRequestProperty("Accept", "application/json")
            bearer?.let { setRequestProperty("Authorization", "Bearer $it") }
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..399) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            Response(code, text)
        } catch (e: IOException) {
            throw AgentCloudException("No connection to the Virlin cloud. Check the internet and try again.", e)
        } finally {
            conn.disconnect()
        }
    }
}

class AgentCloudException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Supabase Auth over plain HTTPS: Google sign-in with PKCE, refresh and sign out. */
internal object SupabaseAuth {
    data class Session(
        val accessToken: String,
        val refreshToken: String,
        val expiresAtEpochSec: Long,
        val userId: String,
        val email: String?,
    )

    private val random = SecureRandom()

    fun newVerifier(): String {
        val bytes = ByteArray(48)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    /** Opens in the browser; Supabase sends the user to Google and back to [AgentCloud.CALLBACK_URL]. */
    fun googleAuthorizeUrl(verifier: String): Uri =
        Uri.parse("${AgentCloud.SUPABASE_URL}/auth/v1/authorize").buildUpon()
            .appendQueryParameter("provider", "google")
            .appendQueryParameter("redirect_to", AgentCloud.CALLBACK_URL)
            .appendQueryParameter("code_challenge", challenge(verifier))
            .appendQueryParameter("code_challenge_method", "s256")
            .build()

    suspend fun exchangeCode(code: String, verifier: String): Session {
        val res = AgentHttp.send(
            "POST", "${AgentCloud.SUPABASE_URL}/auth/v1/token?grant_type=pkce",
            body = JSONObject().put("auth_code", code).put("code_verifier", verifier).toString(),
        )
        return parseSession(res, "Sign-in did not finish")
    }

    suspend fun refresh(refreshToken: String): Session {
        val res = AgentHttp.send(
            "POST", "${AgentCloud.SUPABASE_URL}/auth/v1/token?grant_type=refresh_token",
            body = JSONObject().put("refresh_token", refreshToken).toString(),
        )
        return parseSession(res, "Your sign-in has expired")
    }

    suspend fun signOut(accessToken: String) {
        runCatching { AgentHttp.send("POST", "${AgentCloud.SUPABASE_URL}/auth/v1/logout?scope=local", bearer = accessToken) }
    }

    /** Readable reason from a callback such as `virlin://auth-callback?error=...`. */
    fun callbackError(uri: Uri): String? {
        val fragment = uri.fragment?.let { Uri.parse("x://x?$it") }
        val code = uri.getQueryParameter("error") ?: fragment?.getQueryParameter("error") ?: return null
        val description = uri.getQueryParameter("error_description") ?: fragment?.getQueryParameter("error_description")
        return friendlyError(description ?: code)
    }

    fun friendlyError(raw: String): String = when {
        raw.contains("already has an owner", ignoreCase = true) ||
            raw.contains("Database error saving new user", ignoreCase = true) ->
            "This Virlin cloud already belongs to another Google account. Sign in with the account you used first."
        raw.contains("provider is not enabled", ignoreCase = true) ->
            "Google sign-in is not switched on in Supabase yet."
        else -> raw
    }

    private fun parseSession(res: AgentHttp.Response, failure: String): Session {
        if (!res.ok) {
            val reason = runCatching { res.json().let { it.optString("error_description").ifBlank { it.optString("msg") } } }
                .getOrNull().orEmpty()
            throw AgentCloudException(if (reason.isBlank()) "$failure (${res.code})." else "$failure: ${friendlyError(reason)}")
        }
        val j = res.json()
        val user = j.optJSONObject("user") ?: JSONObject()
        val expiresAt = j.optLong("expires_at", 0L).takeIf { it > 0 }
            ?: (System.currentTimeMillis() / 1000 + j.optLong("expires_in", 3600L))
        return Session(
            accessToken = j.getString("access_token"),
            refreshToken = j.getString("refresh_token"),
            expiresAtEpochSec = expiresAt,
            userId = user.optString("id"),
            email = user.optString("email").takeIf { it.isNotBlank() },
        )
    }
}
