package com.virlin.app.platform.agent

import android.util.Log
import com.virlin.app.domain.VirlinGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Agent control phase 2: while Virlin is on screen, checks the user's Supabase project every few
 * seconds for commands an assistant queued, runs each one ONCE through Virlin's own command
 * engine ([VirlinGraph.commands]: resolver → executor → VirlinActions), and writes the outcome back.
 *
 * Exactly once: the server's `claim_agent_commands` moves a row from pending to claimed in one
 * statement, so a command is handed out once; expired rows (15 minutes) are never handed out.
 * The relay never touches Room or a DAO. Waking a closed app is phase 3.
 */
internal object AgentCommandRelay {
    private const val TAG = "AgentCommandRelay"
    private const val POLL_MS = 3_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runMutex = Mutex()
    @Volatile private var loop: Job? = null

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                try {
                    processPending()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    Log.d(TAG, "command check failed: ${e.message}")
                }
                delay(POLL_MS)
            }
        }
    }

    fun stop() {
        loop?.cancel()
        loop = null
    }

    /** Claims and runs every waiting command. Returns how many ran. */
    suspend fun processPending(): Int = runMutex.withLock {
        val token = AgentLink.controlToken() ?: return 0
        val deviceKey = AgentLink.deviceKey ?: return 0
        val res = AgentHttp.send(
            "POST", "${AgentCloud.SUPABASE_URL}/rest/v1/rpc/claim_agent_commands",
            bearer = token, body = JSONObject().put("p_device_key", deviceKey).toString(),
        )
        if (!res.ok) throw AgentCloudException("Could not check for commands (${res.code}).")
        val rows = JSONArray(res.body.ifBlank { "[]" })
        if (rows.length() == 0) return 0
        // A claimed command must finish even if Virlin leaves the screen meanwhile.
        withContext(NonCancellable) {
            VirlinGraph.ensureReady()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val id = row.optString("id")
                if (id.isBlank()) continue
                val reply = try {
                    execute(row)
                } catch (e: Exception) {
                    Log.w(TAG, "command $id failed", e)
                    AgentRemoteCommand.Reply(AgentRemoteCommand.FAILED, JSONObject().put("message", "Something went wrong on the phone. Nothing was changed by this command."))
                }
                finish(id, reply)
                AgentLink.noteRemoteCommand("${actorName(row.optString("actor_name"), row.optString("actor"))} · ${reply.result.optString("message").take(120)}")
            }
            AgentLink.uploadNow()
        }
        rows.length()
    }

    private suspend fun execute(row: JSONObject): AgentRemoteCommand.Reply {
        val args = row.optJSONObject("args") ?: JSONObject()
        return when (val decoded = AgentRemoteCommand.decode(row.optString("kind"), args, VirlinGraph.timeParser)) {
            is AgentRemoteCommand.Decoded.Answer -> AgentRemoteCommand.Reply(decoded.status, decoded.result)
            is AgentRemoteCommand.Decoded.Ok -> AgentRemoteCommand.reply(VirlinGraph.commands.submit(decoded.command))
        }
    }

    private suspend fun finish(id: String, reply: AgentRemoteCommand.Reply) {
        val token = AgentLink.controlToken() ?: return
        val res = AgentHttp.send(
            "POST", "${AgentCloud.SUPABASE_URL}/rest/v1/rpc/finish_agent_command",
            bearer = token,
            body = JSONObject().put("p_id", id).put("p_status", reply.status).put("p_result", reply.result).toString(),
        )
        if (!res.ok) Log.w(TAG, "could not report command $id (${res.code}): ${res.body.take(160)}")
    }

    /** The server sends the assistant's registered name (for example "Claude") beside its client id. */
    private fun actorName(name: String, actor: String): String = when {
        name.isNotBlank() -> name.take(40)
        actor.isBlank() || actor == "owner" -> "You"
        else -> "An assistant"
    }
}
