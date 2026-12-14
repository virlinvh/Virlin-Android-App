package com.virlin.app.ui.screens

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.virlin.app.domain.VirlinGraph
import com.virlin.app.domain.action.ActionResult
import com.virlin.app.domain.action.VirlinActions
import com.virlin.app.domain.repository.WorkStreamRepository
import com.virlin.app.domain.time.VirlinClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Duration

/**
 * Stream intents from the Now screen and the Stream Detail screen. This ViewModel owns NO
 * domain rules: it forwards user intent to the unified [VirlinActions] and logs the
 * structured result. Screens observe the outcome through the domain repository → display
 * projection; they never mutate anything themselves.
 *
 * Proof slice: every state-changing control on Now (Focus, Leave & Remember, Done) and on
 * Stream Detail (Done, Focus, give it N more minutes, +2m, Blocked) goes through here.
 */
class NowViewModel(
    private val actions: VirlinActions = VirlinGraph.actions,
    private val clock: VirlinClock = VirlinGraph.clock,
    repository: WorkStreamRepository = VirlinGraph.repository
) : ViewModel(), AttentionIntents {
    /**
     * Day totals refresh on execution changes and a slow ticker — never every second.
     * Scanning all focus sessions / external intervals on the 1 Hz path froze Now after bulk import.
     */
    val daySummary: StateFlow<NowDaySummaryValues> = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(Unit)
            kotlinx.coroutines.delay(5_000)
        }
    }.combine(combine(repository.streams, repository.tasks) { streams, tasks -> streams to tasks }) { _, state -> state }
        .map { state ->
            try {
                val now = clock.now()
                val sessions = repository.allFocusSessions()
                val intervals = repository.externalRunIntervals()
                val zone = java.time.ZoneId.systemDefault()
                val live = state.first.mapNotNull { stream ->
                    stream.processingStartedAt?.takeIf {
                        stream.state == com.virlin.app.domain.model.WorkStreamState.PROCESSING && !stream.externalTrackingPaused
                    }?.let {
                        com.virlin.app.domain.model.ExternalRunInterval(stream.id, stream.activeTaskId, it,
                            minOf(now, stream.checkAt ?: now))
                    }
                } + state.second.mapNotNull { task ->
                    val execution = task.execution ?: return@mapNotNull null
                    execution.processingStartedAt?.takeIf {
                        execution.state == com.virlin.app.domain.model.WorkStreamState.PROCESSING &&
                            !execution.externalTrackingPaused
                    }?.let {
                        com.virlin.app.domain.model.ExternalRunInterval(task.id, task.id, it,
                            minOf(now, execution.checkAt ?: now))
                    }
                }
                val totals = com.virlin.app.domain.model.DailyExecution.calculate(intervals + live, sessions, now, zone)
                NowDaySummaryValues(
                    timeFocused = com.virlin.app.domain.model.DailyFocus.label(
                        com.virlin.app.domain.model.DailyFocus.seconds(sessions, now, zone)),
                    timeSaved = com.virlin.app.domain.model.DailyFocus.label(totals.freedSeconds),
                    timeExternal = com.virlin.app.domain.model.DailyFocus.label(totals.externalSeconds),
                    savedUnit = "Time freed"
                )
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                NowDaySummaryValues(timeSaved = "Unavailable")
            }
        }.flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0), NowDaySummaryValues(timeSaved = "Loading"))

    private val executionRepository = com.virlin.app.domain.repository.ExecutionViewRepository(repository, viewModelScope)
    val timersRunning: StateFlow<Boolean> = combine(repository.streams, repository.tasks) { streams, tasks ->
        streams.any { !it.state.isTerminal && (it.state == com.virlin.app.domain.model.WorkStreamState.FOCUS ||
            (it.state == com.virlin.app.domain.model.WorkStreamState.PROCESSING && it.processingStartedAt != null)) } ||
            tasks.any { !it.status.isTerminal && it.execution?.let { e ->
                e.state == com.virlin.app.domain.model.WorkStreamState.FOCUS ||
                    (e.state == com.virlin.app.domain.model.WorkStreamState.PROCESSING && e.processingStartedAt != null)
            } == true }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val _masterPauseMessage = MutableStateFlow<String?>(null)
    val masterPauseMessage = _masterPauseMessage.asStateFlow()
    private val _pausingTimers = MutableStateFlow(false)
    val pausingTimers = _pausingTimers.asStateFlow()

    fun pauseAllTimers() {
        if (_pausingTimers.value) return
        val resume = !timersRunning.value
        _pausingTimers.value = true
        viewModelScope.launch {
            try {
                _masterPauseMessage.value = when (val result = if (resume) actions.resumeAllTimers() else actions.pauseAllTimers()) {
                    is ActionResult.Success -> if (resume) {
                        if (result.value > 0) "Tasks resumed · Time preserved" else "No master-paused tasks to resume"
                    } else "All tasks paused · Time saved"
                    else -> { log("toggleAllTimers", result); "Could not change timers. Please try again." }
                }
            } finally { _pausingTimers.value = false }
        }
    }

    /**
     * Hierarchy shown on the Current Focus card, derived from the domain on every change.
     * `WorkStream.activeTaskId` is the only current-task truth; nothing is cached here.
     */
    val currentFocus: StateFlow<CurrentFocusProjection?> = combine(
        executionRepository.projects, executionRepository.streams, executionRepository.tasks
    ) { p, s, t -> NowPresentation.currentFocus(p, s, t) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
            NowPresentation.currentFocus(executionRepository.projects.value, executionRepository.streams.value, executionRepository.tasks.value))

    /** Attention kinds for the Needs You cards (domain CHECK + snooze reason). */
    val attention: StateFlow<Map<String, AttentionKind>> = combine(executionRepository.streams, executionRepository.projects, executionRepository.tasks) { s, p, t ->
        NowPresentation.attention(s, p, t)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
        NowPresentation.attention(executionRepository.streams.value, executionRepository.projects.value, executionRepository.tasks.value))

    val contextPaths: StateFlow<Map<String, List<String>>> = combine(executionRepository.streams, executionRepository.projects, executionRepository.tasks) { s, p, t ->
        s.associate { it.id to com.virlin.app.domain.external.ExternalWork.context(it, p, t) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), executionRepository.streams.value.associate {
        it.id to com.virlin.app.domain.external.ExternalWork.context(it, executionRepository.projects.value, executionRepository.tasks.value)
    })

    /** Projects (identity source for Needs You cards): the same repository flow, no copy of icon data anywhere else. */
    val projects: StateFlow<List<com.virlin.app.domain.model.Project>> = executionRepository.projects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), executionRepository.projects.value)
    val ownerStreams: StateFlow<List<com.virlin.app.domain.model.WorkStream>> = repository.streams

    /** Only human, executable leaves belong in the focus recommendation list. */
    val readyFocusIds: StateFlow<Set<String>> = combine(repository.streams, repository.tasks, repository.projects) { streams, tasks, projects ->
        val parents = tasks.mapNotNull { it.parentTaskId }.toSet()
        val streamsById = streams.associateBy { it.id }
        val tasksById = tasks.associateBy { it.id }
        com.virlin.app.domain.model.executionItems(streams, tasks).mapNotNull { item ->
            if (item.state != com.virlin.app.domain.model.WorkStreamState.READY || item.id in parents) return@mapNotNull null
            val task = tasksById[item.id]
            if (task != null && task.status.isTerminal) return@mapNotNull null
            val modeTarget = task?.workStreamId?.let { streamsById[it] }?.copy(activeTaskId = task.id) ?: item
            if (com.virlin.app.domain.model.ExecutionModeResolver.resolveCurrent(modeTarget, projects, tasks) !=
                com.virlin.app.domain.model.EffectiveExecutionMode.HUMAN) return@mapNotNull null
            item.id
        }.toSet()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Labels only for ready-to-focus ids — never for every stream/task in a bulk import. */
    val readyFocusedLabels: StateFlow<Map<String, String>> = readyFocusIds.combine(repository.tasks) { ids, tasks ->
        if (ids.isEmpty()) emptyMap()
        else {
            val sessions = try { repository.allFocusSessions() } catch (_: Exception) { emptyList() }
            val now = clock.now()
            ids.associateWith { WhenFreePresentation.focusedLabel(it, tasks, sessions, now) }
        }
    }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** When each Needs You stream started waiting (domain timestamp) — drives the live timer and ordering. */
    val waitingSince: StateFlow<Map<String, java.time.Instant>> = executionRepository.streams
        .map { NowPresentation.waitingSince(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), NowPresentation.waitingSince(executionRepository.streams.value))

    /**
     * THE Needs You attention queue: ordered stream ids, index + 1 = the item's effective rank.
     * Projected once from the domain (`NeedsYouOrder.queue`) — the UI never computes an order or a
     * rank of its own, so there is exactly one source of truth for "who is #1".
     */
    val needsYouQueue: StateFlow<List<String>> = executionRepository.streams
        .map { s -> com.virlin.app.domain.attention.NeedsYouOrder.queue(s).map { it.stream.id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
            com.virlin.app.domain.attention.NeedsYouOrder.queue(executionRepository.streams.value).map { it.stream.id })

    /**
     * The Needs You DISPLAY sort (Phase 06) — a presentation preference owned here, so it survives
     * recomposition and navigation for the session. It never touches the canonical queue: it only
     * chooses the order the same entries are rendered in. Not persisted (no database).
     */
    private val _needsYouSort = MutableStateFlow(NeedsYouSortMode.PRIORITY)
    val needsYouSort: StateFlow<NeedsYouSortMode> = _needsYouSort.asStateFlow()
    fun setNeedsYouSort(mode: NeedsYouSortMode) { _needsYouSort.value = mode }

    /** The ids to render, in DISPLAY order. Each card still takes its rank from [needsYouQueue]. */
    val needsYouDisplay: StateFlow<List<String>> = combine(executionRepository.streams, executionRepository.projects, _needsYouSort) { streams, projects, mode ->
        NeedsYouSort.display(com.virlin.app.domain.attention.NeedsYouOrder.queue(streams), mode,
            projects.associate { it.id to it.title }).map { it.stream.id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
        NeedsYouSort.display(com.virlin.app.domain.attention.NeedsYouOrder.queue(executionRepository.streams.value), NeedsYouSortMode.PRIORITY).map { it.stream.id })

    /**
     * Each Needs You item's attention target (`checkAt`) — the Phase 05 temporal truth the card's
     * `HH:MM:SS` / `+HH:MM:SS` timer is derived from. One projection, no per-card state.
     */
    val attentionDueAt: StateFlow<Map<String, java.time.Instant>> = executionRepository.streams
        .map { list -> list.filter { it.state == com.virlin.app.domain.model.WorkStreamState.CHECK }.mapNotNull { s -> s.checkAt?.let { s.id to it } }.toMap() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
            executionRepository.streams.value.filter { it.state == com.virlin.app.domain.model.WorkStreamState.CHECK }.mapNotNull { s -> s.checkAt?.let { s.id to it } }.toMap())

    /**
     * WORKING FOR YOU (Phase 10): the external runs projected from the domain — soonest check
     * first. Due checks appear only in Needs You; their external run remains tracked.
     * No execution is duplicated, and no countdown is stored anywhere.
     */
    val externalWork: StateFlow<List<com.virlin.app.domain.external.ExternalWorkItem>> =
        combine(executionRepository.streams, executionRepository.stages, executionRepository.projects, executionRepository.tasks) { s, st, p, t ->
            com.virlin.app.domain.external.ExternalWork.workingForYou(s, clock.now(), st, p, t)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000),
            com.virlin.app.domain.external.ExternalWork.workingForYou(
                executionRepository.streams.value, clock.now(), executionRepository.stages.value,
                executionRepository.projects.value, executionRepository.tasks.value))

    /** Stages of one external run, for the detail surface. Read through the action layer. */
    suspend fun stagesOf(streamId: String) = actions.externalStages(streamId)

    /** Delegate work to an external actor (Phase 10 creation path). */
    fun startExternalWork(request: com.virlin.app.domain.action.StartExternalWork) {
        viewModelScope.launch { log("startExternalWork", actions.startExternalWork(request)) }
    }

    /** START NEXT STAGE — the next planned external step begins; back to Working For You. */
    fun startNextExternalStage(streamId: String) {
        viewModelScope.launch { log("startNextExternalStage", actions.startNextExternalStage(streamId)) }
    }

    /** CHECK -> "result ready": stays human attention until focused or deferred. */
    fun markExternalResultReady(streamId: String) {
        viewModelScope.launch { log("markExternalResultReady", actions.markExternalResultReady(streamId)) }
    }

    /** FOCUS NOW on a ready external result (Phase 09 focus rules, same work item). */
    fun focusExternalResult(streamId: String) {
        viewModelScope.launch { log("focusExternalResult", actions.focusExternalResult(streamId)) }
    }

    private fun log(name: String, result: ActionResult<*>) {
        if (result !is ActionResult.Success) Log.w(TAG, "$name -> $result")
    }

    /** The single lightweight chooser open on Now, if any. Never more than one at a time. */
    sealed interface Chooser {
        val streamId: String
        data class Leave(override val streamId: String) : Chooser
        data class HandOff(override val streamId: String) : Chooser
        data class CheckOutcome(override val streamId: String) : Chooser
        data class StillRunning(override val streamId: String) : Chooser
        data class ResultReady(override val streamId: String) : Chooser
        /** Push a pending/due return later (human return or result-ready), reason unchanged. */
        data class Defer(override val streamId: String) : Chooser
        /** Custom minutes for the given intent. */
        data class Custom(override val streamId: String, val intent: TimedIntent) : Chooser
    }
    enum class TimedIntent { LEAVE, HAND_OFF, STILL_RUNNING, RESULT_READY_LATER, DEFER_RETURN }

    /** Shared intent implementation (also used by the Agent's CONTROL mode). */
    private val intents = AttentionIntentController(actions, clock, executionRepository, viewModelScope)

    val taskItems: StateFlow<List<com.virlin.app.domain.model.Task>> = executionRepository.tasks

    override val chooser: StateFlow<Chooser?> get() = intents.chooser
    val feedback: StateFlow<String?> get() = intents.feedback
    val pendingWorkStreamCompletion: StateFlow<String?> get() = intents.pendingWorkStreamCompletion

    override fun openLeave(streamId: String) = intents.openLeave(streamId)
    override fun openHandOff(streamId: String) = intents.openHandOff(streamId)
    override fun openCheck(streamId: String) = intents.openCheck(streamId)
    override fun openStillRunning(streamId: String) = intents.openStillRunning(streamId)
    override fun openResultReady(streamId: String) = intents.openResultReady(streamId)
    override fun openDefer(streamId: String) = intents.openDefer(streamId)
    override fun openCustom(streamId: String, intent: TimedIntent) = intents.openCustom(streamId, intent)
    override fun dismissChooser() = intents.dismissChooser()
    override fun leave(streamId: String, minutes: Long?) = intents.leave(streamId, minutes)
    override fun pauseFocus(streamId: String) = intents.pauseFocus(streamId)
    fun resumeFocus(streamId: String) = intents.resumeFocus(streamId)
    override fun handOff(streamId: String, minutes: Long?) = intents.handOff(streamId, minutes)
    override fun stillRunning(streamId: String, minutes: Long) = intents.stillRunning(streamId, minutes)
    override fun resultReadyNow(streamId: String) = intents.resultReadyNow(streamId)
    override fun resultReadyLater(streamId: String, minutes: Long) = intents.resultReadyLater(streamId, minutes)
    override fun deferReturn(streamId: String, minutes: Long) = intents.deferReturn(streamId, minutes)
    override fun block(streamId: String) = intents.block(streamId)
    override fun customMinutes(streamId: String, intent: TimedIntent, minutes: Long) = intents.customMinutes(streamId, intent, minutes)

    fun focus(streamId: String) = intents.focus(streamId)
    /** "Not now" from the control sheet: the existing markReady action. */
    fun markReady(streamId: String) = intents.markReady(streamId)
    /** Move a Needs You item to a 1-based queue position; the others shift automatically (Phase 1 rule). */
    /** Phase 09: the post-COMPLETE continuation (FOCUS NEXT / DONE FOR NOW). */
    val completedFocus: StateFlow<AttentionIntentController.CompletedFocus?> get() = intents.completedFocus
    fun focusNextAfterCompletion() = intents.focusNextAfterCompletion()
    fun dismissCompletedFocus() = intents.dismissCompletedFocus()

    fun reorderNeedsYou(streamId: String, position: Int) = intents.reorderNeedsYou(streamId, position)
    /** Priority editor SAVE (Phase 04): move now + remember the preference according to its scope. */
    fun setNeedsYouPriority(streamId: String, position: Int, scope: com.virlin.app.domain.attention.PriorityScope) =
        intents.setNeedsYouPriority(streamId, position, scope)
    fun saveNeedsYouPriority(streamId: String, position: Int,
        scope: com.virlin.app.domain.attention.PriorityScope, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            onResult(actions.setNeedsYouPriority(streamId, position, scope) is ActionResult.Success)
        }
    }
    /** The item's stored durable policy, if any (Room-backed; read off the main thread). */
    suspend fun priorityPreference(streamId: String) = actions.priorityPreference(streamId)

    /** "Remove saved priority": forget the durable policy; the current queue order is untouched. */
    fun clearPriorityPreference(streamId: String) {
        viewModelScope.launch { actions.clearPriorityPreference(streamId) }
    }
    /** A planned check/return time arrived (the in-app ticker's scheduling stand-in). */
    fun checkDue(streamId: String) = intents.checkDue(streamId)
    /** "Still running — give it N more minutes." From CHECK or PROCESSING. */
    fun continueProcessing(streamId: String, minutes: Long) = intents.continueProcessing(streamId, minutes)
    /** COMPLETE: task-first; whole-stream completion only after explicit confirmation. */
    fun complete(streamId: String) = intents.complete(streamId)
    fun confirmCompleteWorkStream() = intents.confirmCompleteWorkStream()
    fun dismissWorkStreamCompletion() = intents.dismissWorkStreamCompletion()
    /** Stream Detail's "Done" — explicit whole-stream completion from that screen. */
    fun completeStream(streamId: String) = intents.completeStream(streamId)

    private companion object { const val TAG = "NowActions" }
}
