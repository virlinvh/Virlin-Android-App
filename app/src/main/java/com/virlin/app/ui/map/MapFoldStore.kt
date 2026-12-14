package com.virlin.app.ui.map

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Where the map's BRANCH FOLD memory lives — which node ids are collapsed, per project.
 *
 * View-only: never rewrites Projects / WorkStreams / Tasks. Same storage shape as
 * [MapAppearanceStore] (small JSON in app files, no Room migration). Survives leaving the map,
 * process death, and app restart.
 */
class MapFoldStore(context: Context) {

    private val file = File(context.filesDir, "map_folds.json")
    private val scope = CoroutineScope(Dispatchers.IO)
    private val mutex = Mutex()
    private val removedProjects = mutableSetOf<String>()
    private var loaded = false
    private val cache = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    val all: StateFlow<Map<String, Set<String>>> = cache

    init {
        scope.launch { mutex.withLock { if (!loaded) { cache.value = read(); loaded = true } } }
    }

    /** Immediate cache read (empty until the first load finishes). */
    fun collapsedOf(projectId: String): Set<String> =
        cache.value[projectId] ?: emptySet()

    suspend fun snapshot(projectId: String): Set<String> = mutex.withLock {
        if (!loaded) { cache.value = read(); loaded = true }
        cache.value[projectId] ?: emptySet()
    }

    fun save(projectId: String, collapsed: Set<String>) {
        scope.launch { replace(projectId, collapsed) }
    }

    /** Same as [save], but waits until the file write finishes (tests / cleanup). */
    suspend fun replace(projectId: String, collapsed: Set<String>) = mutex.withLock {
        if (!loaded) { cache.value = read(); loaded = true }
        if (projectId in removedProjects) return@withLock
        val next = collapsed.filter { it.isNotBlank() }.toSet()
        cache.value = if (next.isEmpty()) cache.value - projectId
        else cache.value + (projectId to next)
        write(cache.value).getOrThrow()
    }

    suspend fun remove(projectId: String) = mutex.withLock {
        if (!loaded) { cache.value = read(); loaded = true }
        removedProjects += projectId
        val remaining = cache.value - projectId
        write(remaining).getOrThrow()
        cache.value = remaining
    }

    /** Drop fold entries for deleted owners so stale ids cannot hide new work. */
    suspend fun removeOwners(ids: Set<String>) = mutex.withLock {
        if (!loaded) { cache.value = read(); loaded = true }
        if (ids.isEmpty()) return@withLock
        val remaining = cache.value.mapValues { (_, collapsed) -> collapsed - ids }
            .filterValues { it.isNotEmpty() }
        write(remaining).getOrThrow()
        cache.value = remaining
    }

    private suspend fun read(): Map<String, Set<String>> = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists() && !File(file.path + ".bak").exists()) {
                return@runCatching emptyMap<String, Set<String>>()
            }
            val root = JSONObject(android.util.AtomicFile(file).openRead().bufferedReader().use { it.readText() })
            buildMap {
                root.keys().forEach { projectId ->
                    val arr = root.optJSONArray(projectId) ?: return@forEach
                    put(projectId, (0 until arr.length()).mapNotNullTo(mutableSetOf()) {
                        arr.optString(it).takeIf { id -> id.isNotBlank() }
                    })
                }
            }
        }.getOrDefault(emptyMap())
    }

    private suspend fun write(all: Map<String, Set<String>>) = withContext(Dispatchers.IO) {
        runCatching {
            val root = JSONObject()
            all.forEach { (projectId, collapsed) ->
                root.put(projectId, JSONArray().also { a -> collapsed.forEach(a::put) })
            }
            val atomic = android.util.AtomicFile(file)
            val output = atomic.startWrite()
            try {
                output.write(root.toString().toByteArray(Charsets.UTF_8))
                atomic.finishWrite(output)
            } catch (e: Exception) {
                atomic.failWrite(output)
                throw e
            }
        }
    }

    companion object {
        @Volatile private var instance: MapFoldStore? = null
        fun get(context: Context): MapFoldStore = instance ?: synchronized(this) {
            instance ?: MapFoldStore(context.applicationContext).also { instance = it }
        }
    }
}
