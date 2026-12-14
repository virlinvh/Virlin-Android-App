package com.virlin.app.mock

import com.virlin.app.debug.VirlinStartup
import com.virlin.app.domain.model.FocusInvestment
import com.virlin.app.domain.model.FocusSession
import com.virlin.app.domain.model.TaskHierarchy
import com.virlin.app.domain.model.WorkStreamState
import com.virlin.app.domain.repository.WorkStreamRepository
import com.virlin.app.domain.time.VirlinClock
import com.virlin.app.model.StreamState
import com.virlin.app.model.WorkStream as DisplayStream
import com.virlin.app.domain.model.WorkStream as DomainStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/**
 * ONE-WAY projection: domain repository → MockData display list.
 *
 * Structural changes rebuild rows once. The 1 Hz clock only patches timer fields on timed
 * rows and never re-queries Room or walks task ancestry — large bulk imports stay scrollable.
 */
object DomainDisplayBridge {

    private var job: Job? = null
    private val focusSessionCache = AtomicReference<Map<String, List<FocusSession>>>(emptyMap())

    fun start(scope: CoroutineScope, repository: WorkStreamRepository, clock: VirlinClock) {
        if (job?.isActive == true) return
        val executionRepository = com.virlin.app.domain.repository.ExecutionViewRepository(repository, scope)
        job = scope.launch {
            val ticks = flow {
                while (true) {
                    emit(clock.now())
                    delay(1000)
                }
            }
            launch {
                executionRepository.streams
                    .map { list -> list.map { StructuralKey(it) } }
                    .distinctUntilChanged()
                    .collect {
                        val now = clock.now()
                        val domainStreams = executionRepository.streams.value
                        val tasks = repository.tasks.value
                        val splitByStream = refreshFocusCache(domainStreams, executionRepository, now)
                        fullSync(domainStreams, tasks, now, splitByStream)
                        VirlinStartup.markOnceMockEmit(
                            "domainStreams=${domainStreams.size} focus=${domainStreams.count { it.state == WorkStreamState.FOCUS }}"
                        )
                    }
            }
            launch {
                ticks.collect { now ->
                    val domainStreams = executionRepository.streams.value
                    val timedIds = HashSet<String>()
                    val byId = HashMap<String, DomainStream>(domainStreams.size)
                    for (stream in domainStreams) {
                        byId[stream.id] = stream
                        if (stream.state == WorkStreamState.FOCUS ||
                            (stream.state == WorkStreamState.PROCESSING && stream.processingStartedAt != null) ||
                            stream.state == WorkStreamState.CHECK ||
                            stream.state == WorkStreamState.SNOOZED
                        ) timedIds += stream.id
                    }
                    if (timedIds.isEmpty()) return@collect
                    val cached = focusSessionCache.get()
                    MockData.mutate { display ->
                        var changed = false
                        val out = ArrayList<DisplayStream>(display.size)
                        for (row in display) {
                            val domain = if (row.id in timedIds) byId[row.id] else null
                            if (domain == null) {
                                out += row
                            } else {
                                val split = if (domain.state == WorkStreamState.FOCUS) {
                                    val sessions = cached[domain.id].orEmpty()
                                    val paused = sessions.none { it.isOpen }
                                    val held = if (paused) sessions.maxByOrNull { it.startedAt }?.id else null
                                    FocusInvestment.split(sessions, domain.activeTaskId, now, held) to paused
                                } else null
                                val next = tickTimers(row, domain, now, split?.first, split?.second == true)
                                changed = changed || next != row
                                out += next
                            }
                        }
                        if (changed) out else display
                    }
                }
            }
        }
    }

    private data class StructuralKey(
        val id: String,
        val state: WorkStreamState,
        val title: String,
        val projectId: String?,
        val nextHumanAction: String?,
        val blockerReason: String?,
        val processingStartedAt: Instant?,
        val checkAt: Instant?,
        val activeTaskId: String?,
        val attentionRank: Int?,
        val snoozeReason: com.virlin.app.domain.model.SnoozeReason?,
        val externalTrackingPaused: Boolean,
        val updatedAt: Instant,
    ) {
        constructor(s: DomainStream) : this(
            s.id, s.state, s.title, s.projectId, s.nextHumanAction, s.blockerReason,
            s.processingStartedAt, s.checkAt, s.activeTaskId, s.attentionRank,
            s.snoozeReason, s.externalTrackingPaused, s.updatedAt
        )
    }

    private suspend fun refreshFocusCache(
        domainStreams: List<DomainStream>,
        executionRepository: com.virlin.app.domain.repository.ExecutionViewRepository,
        now: Instant,
    ): Map<String, Pair<FocusInvestment.Split, Boolean>> {
        val focusStreams = domainStreams.filter { it.state == WorkStreamState.FOCUS }
        if (focusStreams.isEmpty()) {
            focusSessionCache.set(emptyMap())
            return emptyMap()
        }
        val sessionsByStream = HashMap<String, List<FocusSession>>(focusStreams.size)
        val splitByStream = HashMap<String, Pair<FocusInvestment.Split, Boolean>>(focusStreams.size)
        for (s in focusStreams) {
            val sessions = runCatching { executionRepository.getFocusSessions(s.id) }.getOrDefault(emptyList())
            sessionsByStream[s.id] = sessions
            val paused = sessions.none { it.isOpen }
            val held = if (paused) sessions.maxByOrNull { it.startedAt }?.id else null
            splitByStream[s.id] = FocusInvestment.split(sessions, s.activeTaskId, now, held) to paused
        }
        focusSessionCache.set(sessionsByStream)
        return splitByStream
    }

    private fun fullSync(
        domainStreams: List<DomainStream>,
        tasks: List<com.virlin.app.domain.model.Task>,
        now: Instant,
        splitByStream: Map<String, Pair<FocusInvestment.Split, Boolean>>,
    ) {
        val byId = domainStreams.associateBy { it.id }
        val tasksById = tasks.associateBy { it.id }
        MockData.mutate { display ->
            val known = display.map { it.id }.toHashSet()
            val added = domainStreams.filter { it.id !in known }.map { s ->
                DisplayStream(
                    id = s.id,
                    title = s.title,
                    subtitle = s.nextHumanAction ?: "",
                    projectId = s.projectId,
                    state = toDisplayState(s.state),
                    nextAction = s.nextHumanAction
                )
            }
            (display + added).filter { it.id in byId }.map { d ->
                val domain = byId[d.id] ?: return@map d
                var row = project(d, domain, now, splitByStream[domain.id]?.first, splitByStream[domain.id]?.second == true)
                tasksById[domain.id]?.let { task ->
                    val crumb = TaskHierarchy.ancestry(tasks, task.id)
                        ?.reversed()?.dropLast(1)?.joinToString(" › ") { node -> node.title }.orEmpty()
                    row = row.copy(title = task.title, subtitle = crumb)
                }
                row
            }
        }
    }

    /** Test-only: stop collectors so a fresh [start] can run after graph reset. */
    internal fun stopForTests() {
        job?.cancel()
        job = null
        focusSessionCache.set(emptyMap())
    }

    /** Seed the domain from the initial mock list — once, at start-up. */
    fun seedFromDisplay(display: List<DisplayStream>, now: Instant): List<DomainStream> {
        val nextOrder = HashMap<String?, Int>()
        return display
            .filter { it.id.isNotBlank() && it.id != "s" }
            .map { d ->
                DomainStream(
                    id = d.id,
                    title = d.title,
                    projectId = d.projectId,
                    tool = d.title.takeIf { it.contains(" · ") }?.substringBefore(" · "),
                    executionPreference = if (d.title.contains(" · ") || d.state == StreamState.PROCESSING || d.state == StreamState.NEEDS_YOU)
                        com.virlin.app.domain.model.ExecutionPreference.EXTERNAL else com.virlin.app.domain.model.ExecutionPreference.HUMAN,
                    state = toDomainState(d.state),
                    nextHumanAction = d.nextAction,
                    blockerReason = d.blockerReason,
                    processingStartedAt = if (d.state == StreamState.PROCESSING) now.minusSeconds(d.processingElapsedSec.toLong()) else null,
                    checkAt = d.checkInRemainingSec?.let { now.plusSeconds(it.toLong()) },
                    sortOrder = nextOrder.merge(d.projectId, 1, Int::plus)!! - 1,
                    createdAt = now,
                    updatedAt = now
                )
            }
    }

    /** Clock tick: timers only — preserve title/subtitle overlays from the last structural sync. */
    private fun tickTimers(
        display: DisplayStream,
        domain: DomainStream,
        now: Instant,
        focus: FocusInvestment.Split?,
        focusPaused: Boolean,
    ): DisplayStream {
        val newState = toDisplayState(domain.state)
        val checkIn = domain.checkAt?.let { Duration.between(now, it).seconds.toInt() }
        val focusSec = focus?.currentSeconds?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
        val priorFocusInvestedSec = focus?.priorSeconds?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 0
        val processingSec = domain.processingStartedAt?.let { Duration.between(it, now).seconds.toInt().coerceAtLeast(0) }
        return display.copy(
            state = newState,
            checkInRemainingSec = when (domain.state) {
                WorkStreamState.PROCESSING, WorkStreamState.SNOOZED, WorkStreamState.CHECK -> checkIn ?: display.checkInRemainingSec
                else -> null
            },
            processingElapsedSec = processingSec ?: display.processingElapsedSec,
            focusInvestedSec = focusSec ?: 0,
            priorFocusInvestedSec = if (domain.state == WorkStreamState.FOCUS) priorFocusInvestedSec else 0,
            focusPaused = domain.state == WorkStreamState.FOCUS && focusPaused,
            isOverdue = newState == StreamState.NEEDS_YOU && (checkIn ?: 0) < 0
        )
    }

    private fun project(
        display: DisplayStream,
        domain: DomainStream,
        now: Instant,
        focus: FocusInvestment.Split? = null,
        focusPaused: Boolean = false
    ): DisplayStream {
        val newState = toDisplayState(domain.state)
        val checkIn = domain.checkAt?.let { Duration.between(now, it).seconds.toInt() }
        val focusSec = focus?.currentSeconds?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt()
        val priorFocusInvestedSec = focus?.priorSeconds?.coerceIn(0L, Int.MAX_VALUE.toLong())?.toInt() ?: 0
        val processingSec = domain.processingStartedAt?.let { Duration.between(it, now).seconds.toInt().coerceAtLeast(0) }
        return display.copy(
            title = domain.title,
            subtitle = domain.nextHumanAction.orEmpty(),
            state = newState,
            nextAction = domain.nextHumanAction,
            blockerReason = domain.blockerReason,
            checkInRemainingSec = when (domain.state) {
                WorkStreamState.PROCESSING, WorkStreamState.SNOOZED, WorkStreamState.CHECK -> checkIn ?: display.checkInRemainingSec
                else -> null
            },
            processingElapsedSec = processingSec ?: display.processingElapsedSec,
            focusInvestedSec = focusSec ?: 0,
            priorFocusInvestedSec = if (domain.state == WorkStreamState.FOCUS) priorFocusInvestedSec else 0,
            focusPaused = domain.state == WorkStreamState.FOCUS && focusPaused,
            isOverdue = newState == StreamState.NEEDS_YOU && (checkIn ?: 0) < 0
        )
    }

    fun toDisplayState(s: WorkStreamState): StreamState = when (s) {
        WorkStreamState.FOCUS -> StreamState.FOCUS
        WorkStreamState.PROCESSING -> StreamState.PROCESSING
        WorkStreamState.CHECK -> StreamState.NEEDS_YOU
        WorkStreamState.READY -> StreamState.READY
        WorkStreamState.SNOOZED -> StreamState.SNOOZED
        WorkStreamState.BLOCKED -> StreamState.BLOCKED
        WorkStreamState.PAUSED -> StreamState.PAUSED
        WorkStreamState.DONE -> StreamState.DONE
    }

    fun toDomainState(s: StreamState): WorkStreamState = when (s) {
        StreamState.FOCUS -> WorkStreamState.FOCUS
        StreamState.PROCESSING -> WorkStreamState.PROCESSING
        StreamState.NEEDS_YOU -> WorkStreamState.CHECK
        StreamState.READY -> WorkStreamState.READY
        StreamState.SNOOZED -> WorkStreamState.SNOOZED
        StreamState.BLOCKED -> WorkStreamState.BLOCKED
        StreamState.PAUSED -> WorkStreamState.PAUSED
        StreamState.DONE -> WorkStreamState.DONE
    }
}
