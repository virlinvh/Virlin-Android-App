package com.virlin.app.platform.agent

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.virlin.app.BuildConfig
import com.virlin.app.domain.VirlinGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * "Connect AI agents" (phase 1 read, phase 2 timers).
 *
 * Signs the phone in to the user's own Supabase project with Google, and keeps one summary row
 * up to date there so an assistant connected through the Virlin MCP connector can answer "what's
 * on my plate?". It only READS Virlin state (through the repository's flows) and never writes to
 * Room itself. Phase 2: while Virlin is on screen, [AgentCommandRelay] picks up timer commands
 * an assistant queued and runs them through Virlin's own command engine. Off by default; nothing
 * leaves the phone until the user signs in and the switch is on.
 */
object AgentLink : DefaultLifecycleObserver {
    data class State(
        val signedIn: Boolean = false,
        val email: String? = null,
        val enabled: Boolean = false,
        val busy: Boolean = false,
        val lastUploadAtMillis: Long = 0L,
        val error: String? = null,
        val hiddenProjectIds: Set<String> = emptySet(),
        /** Phase 2: assistants may control timers while Virlin is open. On by default once connected. */
        val controlEnabled: Boolean = true,
        /** The last command an assistant ran on this phone, e.g. "Claude · Paused 2 timers". */
        val lastCommand: String? = null,
        val lastCommandAtMillis: Long = 0L,
    )

    private const val TAG = "AgentLink"
    private var context: Context? = null
    private var store: AgentSessionStore? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private val uploadMutex = Mutex()
    private var watcher: Job? = null
    @Volatile private var foreground = false

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Idempotent. Call after [VirlinGraph.init] (MainActivity, worker). */
    fun init(context: Context) {
        if (this.context != null) return
        this.context = context.applicationContext
        val s = AgentSessionStore(context)
        store = s
        val session = s.loadSession()
        _state.value = State(
            signedIn = session != null,
            email = session?.email,
            enabled = session != null && s.enabled,
            lastUploadAtMillis = s.lastUploadAtMillis,
            error = s.lastError,
            hiddenProjectIds = s.hiddenProjectIds,
            controlEnabled = s.controlEnabled,
            lastCommand = s.lastCommand,
            lastCommandAtMillis = s.lastCommandAtMillis,
        )
    }

    /** Foreground hooks: publish while Virlin is open, and once more when it goes to the background. */
    fun installLifecycle() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        if (_state.value.enabled) startWatching()
    }

    override fun onStart(owner: LifecycleOwner) {
        foreground = true
        if (_state.value.enabled) {
            startWatching()
            scope.launch { uploadNow() }
        }
        syncRelay()
    }

    override fun onStop(owner: LifecycleOwner) {
        foreground = false
        AgentCommandRelay.stop()
        // Leaving Virlin pauses the Focus timer (FocusAutoPause); publish that a moment later.
        if (_state.value.enabled) context?.let { AgentSnapshotWorker.enqueueSoon(it) }
        watcher?.cancel()
        watcher = null
    }

    // ------------------------------------------------------------------ sign-in

    /** Opens Google sign-in in the browser. The result comes back through [handleCallback]. */
    fun startGoogleSignIn(activityContext: Context) {
        val s = store ?: return
        val verifier = SupabaseAuth.newVerifier()
        s.pendingVerifier = verifier
        setError(null)
        val intent = Intent(Intent.ACTION_VIEW, SupabaseAuth.googleAuthorizeUrl(verifier))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        if (activityContext !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            activityContext.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            setError("No browser was found to open Google sign-in.")
        }
    }

    /** MainActivity hands over `virlin://auth-callback?...`. Returns true when it was ours. */
    fun handleCallback(uri: Uri?): Boolean {
        if (!AgentCloud.isCallback(uri)) return false
        val s = store ?: return true
        scope.launch {
            _state.value = _state.value.copy(busy = true)
            try {
                SupabaseAuth.callbackError(uri!!)?.let { throw AgentCloudException(it) }
                val code = uri.getQueryParameter("code") ?: throw AgentCloudException("Sign-in was cancelled.")
                val verifier = s.pendingVerifier ?: throw AgentCloudException("Sign-in expired. Tap Continue with Google again.")
                val session = SupabaseAuth.exchangeCode(code, verifier)
                s.pendingVerifier = null
                s.saveSession(session)
                s.enabled = true
                _state.value = _state.value.copy(signedIn = true, email = session.email, enabled = true, error = null)
                registerDevice()
                startWatching()
                uploadNow()
                syncRelay()
                context?.let { AgentSnapshotWorker.schedulePeriodic(it) }
            } catch (e: Exception) {
                Log.w(TAG, "sign-in failed", e)
                setError(e.message ?: "Sign-in failed.")
            } finally {
                _state.value = _state.value.copy(busy = false)
            }
        }
        return true
    }

    /** Switch off: stop uploading and remove the summary from the cloud. Switch on: upload now. */
    fun setEnabled(on: Boolean) {
        val s = store ?: return
        if (!_state.value.signedIn) return
        s.enabled = on
        _state.value = _state.value.copy(enabled = on, error = null)
        scope.launch {
            if (on) {
                startWatching()
                uploadNow()
                context?.let { AgentSnapshotWorker.schedulePeriodic(it) }
                syncRelay()
            } else {
                AgentCommandRelay.stop()
                watcher?.cancel(); watcher = null
                context?.let { AgentSnapshotWorker.cancelAll(it) }
                runCatching { deleteSummary() }.onFailure { setError("Couldn't remove the summary from the cloud: ${it.message}") }
            }
        }
    }

    fun setProjectHidden(projectId: String, hidden: Boolean) {
        val s = store ?: return
        val next = s.hiddenProjectIds.toMutableSet().apply { if (hidden) add(projectId) else remove(projectId) }
        s.hiddenProjectIds = next
        _state.value = _state.value.copy(hiddenProjectIds = next)
        if (_state.value.enabled) scope.launch { uploadNow() }
    }

    /** Removes the summary and this phone from the cloud, then forgets the session. */
    fun signOut() {
        val s = store ?: return
        scope.launch {
            _state.value = _state.value.copy(busy = true)
            AgentCommandRelay.stop()
            watcher?.cancel(); watcher = null
            context?.let { AgentSnapshotWorker.cancelAll(it) }
            runCatching { deleteSummary() }
            runCatching {
                val token = validToken()
                AgentHttp.send("DELETE", "${AgentCloud.SUPABASE_URL}/rest/v1/devices?device_key=eq.${s.deviceKey}", bearer = token)
                SupabaseAuth.signOut(token)
            }
            s.clearSession()
            s.enabled = false
            s.lastError = null
            _state.value = State(hiddenProjectIds = s.hiddenProjectIds, controlEnabled = s.controlEnabled)
        }
    }

    /** Phase 2 switch: let assistants control timers while Virlin is open. Off stops it at once. */
    fun setControlEnabled(on: Boolean) {
        val s = store ?: return
        s.controlEnabled = on
        _state.value = _state.value.copy(controlEnabled = on)
        syncRelay()
    }

    /** Runs the command relay only while Virlin is on screen, signed in, sharing on and control on. */
    private fun syncRelay() {
        val st = _state.value
        if (foreground && st.signedIn && st.enabled && st.controlEnabled) AgentCommandRelay.start() else AgentCommandRelay.stop()
    }

    /** A token for the relay, or null when assistants may not control Virlin right now. */
    internal suspend fun controlToken(): String? {
        val st = _state.value
        if (!st.signedIn || !st.enabled || !st.controlEnabled || store == null) return null
        return validToken()
    }

    internal val deviceKey: String? get() = store?.deviceKey

    /** Shown on the Connect AI agents page so the user can see what an assistant did. */
    internal fun noteRemoteCommand(text: String) {
        val now = System.currentTimeMillis()
        store?.let { it.lastCommand = text; it.lastCommandAtMillis = now }
        _state.value = _state.value.copy(lastCommand = text, lastCommandAtMillis = now)
    }

    fun refreshNow() {
        if (_state.value.enabled) scope.launch { uploadNow() }
    }

    // ------------------------------------------------------------------ publishing

    @OptIn(FlowPreview::class)
    private fun startWatching() {
        if (watcher?.isActive == true) return
        val repo = VirlinGraph.repository
        watcher = scope.launch {
            combine(repo.projects, repo.streams, repo.tasks, repo.captures) { p, w, t, c -> listOf(p, w, t, c) }
                .drop(1)
                .debounce(2_000)
                .collect { uploadNow() }
        }
    }

    /** Builds and uploads the summary. Safe to call from any thread; uploads never overlap. */
    suspend fun uploadNow(): Boolean = uploadMutex.withLock {
        val s = store ?: return false
        if (!_state.value.signedIn || !s.enabled) return false
        try {
            VirlinGraph.ensureReady()
            val repo = VirlinGraph.repository
            val payload = AgentSnapshotBuilder.build(AgentSnapshotBuilder.Input(
                projects = repo.projects.value,
                streams = repo.streams.value,
                tasks = repo.tasks.value,
                captures = repo.captures.value,
                sessions = repo.allFocusSessions(),
                taskExecutionEnabled = repo.taskExecutionEnabled,
                hiddenProjectIds = s.hiddenProjectIds,
                now = VirlinGraph.clock.now(),
                zone = VirlinGraph.zone,
                deviceModel = Build.MODEL ?: "Android phone",
                appVersion = BuildConfig.VERSION_NAME,
                appOnScreen = foreground,
            ))
            val session = s.loadSession() ?: throw AgentCloudException("Signed out.")
            val body = JSONObject()
                .put("user_id", session.userId)
                .put("device_key", s.deviceKey)
                .put("schema_version", AgentSnapshotBuilder.SCHEMA)
                .put("as_of", payload.getString("generatedAt"))
                .put("payload", payload)
            val res = AgentHttp.send(
                "POST", "${AgentCloud.SUPABASE_URL}/rest/v1/state_snapshot?on_conflict=user_id",
                bearer = validToken(), body = body.toString(),
                headers = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"),
            )
            if (!res.ok) throw AgentCloudException("Upload failed (${res.code}). ${res.body.take(160)}")
            val now = System.currentTimeMillis()
            s.lastUploadAtMillis = now
            s.lastError = null
            _state.value = _state.value.copy(lastUploadAtMillis = now, error = null)
            true
        } catch (e: Exception) {
            Log.w(TAG, "summary upload failed", e)
            setError(e.message ?: "Upload failed.")
            false
        }
    }

    private suspend fun registerDevice() {
        val s = store ?: return
        val session = s.loadSession() ?: return
        runCatching {
            AgentHttp.send(
                "POST", "${AgentCloud.SUPABASE_URL}/rest/v1/devices?on_conflict=user_id,device_key",
                bearer = validToken(),
                body = JSONObject()
                    .put("user_id", session.userId)
                    .put("device_key", s.deviceKey)
                    .put("name", Build.MODEL ?: "Android phone")
                    .put("app_version", BuildConfig.VERSION_NAME)
                    .put("last_seen_at", java.time.Instant.now().toString())
                    .toString(),
                headers = mapOf("Prefer" to "resolution=merge-duplicates,return=minimal"),
            )
        }.onFailure { Log.w(TAG, "device registration failed", it) }
    }

    private suspend fun deleteSummary() {
        val res = AgentHttp.send("DELETE", "${AgentCloud.SUPABASE_URL}/rest/v1/state_snapshot", bearer = validToken(),
            headers = mapOf("Prefer" to "return=minimal"))
        if (!res.ok) throw AgentCloudException("(${res.code})")
    }

    /** A live access token, refreshed a minute before it expires. */
    private suspend fun validToken(): String = sessionMutex.withLock {
        val s = store ?: throw AgentCloudException("Not ready.")
        val session = s.loadSession() ?: throw AgentCloudException("Signed out.")
        val nowSec = System.currentTimeMillis() / 1000
        if (session.expiresAtEpochSec - nowSec > 60) return session.accessToken
        try {
            val fresh = SupabaseAuth.refresh(session.refreshToken)
            s.saveSession(fresh.copy(email = fresh.email ?: session.email, userId = fresh.userId.ifBlank { session.userId }))
            fresh.accessToken
        } catch (e: AgentCloudException) {
            if (e.cause == null) {
                // The server refused the refresh token: this sign-in is over.
                s.clearSession(); s.enabled = false
                _state.value = State(hiddenProjectIds = s.hiddenProjectIds, controlEnabled = s.controlEnabled, error = "Please sign in again.")
                AgentCommandRelay.stop()
            }
            throw e
        }
    }

    private fun setError(message: String?) {
        store?.lastError = message
        _state.value = _state.value.copy(error = message)
    }
}
