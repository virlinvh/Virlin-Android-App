// Turns the phone's uploaded summary (snapshot schema 1) into short, readable answers.
// The snapshot contract is written by the Android app's AgentSnapshotBuilder; keep both in step.

export type State =
  | 'FOCUS' | 'PROCESSING' | 'CHECK' | 'READY' | 'SNOOZED' | 'BLOCKED' | 'PAUSED' | 'DONE' | string

export interface AttentionItem {
  id: string
  kind: 'workstream' | 'task'
  title: string
  taskTitle?: string | null
  workStreamId?: string | null
  taskId?: string | null
  projectId?: string | null
  state: State
  mode?: string | null
  tool?: string | null
  checkAt?: string | null
  snoozedUntil?: string | null
  snoozeReason?: string | null
  processingStartedAt?: string | null
  externalTrackedSeconds?: number
  externalPaused?: boolean
  attentionRank?: number | null
  nextAction?: string | null
  waitingFor?: string | null
  blocker?: string | null
  updatedAt?: string | null
}

export interface Snapshot {
  schema: number
  generatedAt: string
  timeZone: string
  device?: { model?: string; appVersion?: string }
  hiddenProjectCount?: number
  truncated?: boolean
  /** True when Virlin was on screen when this summary was made (phase 2). */
  appOnScreen?: boolean
  /** True when the Current Focus is inside a project the user hid from assistants. */
  focusHidden?: boolean
  focus: null | {
    itemId: string
    workStreamId?: string | null
    taskId?: string | null
    projectId?: string | null
    title: string
    taskTitle?: string | null
    periodClosedSeconds: number
    openPieceStartedAt?: string | null
    nextAction?: string | null
  }
  attention: AttentionItem[]
  projects: { id: string; title: string; status: string; progressPercent?: number | null }[]
  workstreams: {
    id: string
    title: string
    projectId?: string | null
    state: State
    mode?: string | null
    tool?: string | null
    activeTaskId?: string | null
    nextAction?: string | null
    waitingFor?: string | null
    blocker?: string | null
    checkAt?: string | null
    snoozedUntil?: string | null
    completedAt?: string | null
  }[]
  tasks: {
    id: string
    title: string
    projectId?: string | null
    workStreamId?: string | null
    parentTaskId?: string | null
    status: string
    order?: number
    dueAt?: string | null
    estimateMinutes?: number | null
  }[]
  focusTotals: { workStreamId: string; taskId?: string | null; closedSeconds: number; days?: Record<string, number> }[]
  inbox: { id: string; type: string; title: string; createdAt?: string }[]
}

// ------------------------------------------------------------------ small helpers

export function duration(seconds: number): string {
  const s = Math.max(0, Math.floor(seconds))
  if (s < 60) return s === 0 ? '0m' : '<1m'
  const m = Math.floor(s / 60)
  if (m < 60) return `${m}m`
  const h = Math.floor(m / 60)
  const r = m % 60
  return r === 0 ? `${h}h` : `${h}h ${String(r).padStart(2, '0')}m`
}

function ago(from: Date, now: Date): string {
  const s = Math.round((now.getTime() - from.getTime()) / 1000)
  if (s < 60) return 'just now'
  if (s < 3600) return `${Math.round(s / 60)} min ago`
  if (s < 86400) return `${Math.round(s / 3600)} h ago`
  return `${Math.round(s / 86400)} days ago`
}

function zone(s: Snapshot) {
  return s.timeZone || 'UTC'
}

export function dayKey(d: Date, tz: string): string {
  // en-CA formats as YYYY-MM-DD.
  return new Intl.DateTimeFormat('en-CA', { timeZone: tz, year: 'numeric', month: '2-digit', day: '2-digit' }).format(d)
}

function clock(iso: string | null | undefined, s: Snapshot, now: Date): string {
  if (!iso) return ''
  const d = new Date(iso)
  if (isNaN(d.getTime())) return ''
  const tz = zone(s)
  const time = new Intl.DateTimeFormat('en-US', { timeZone: tz, hour: 'numeric', minute: '2-digit' }).format(d)
  const today = dayKey(now, tz)
  const tomorrow = dayKey(new Date(now.getTime() + 86400000), tz)
  const yesterday = dayKey(new Date(now.getTime() - 86400000), tz)
  const k = dayKey(d, tz)
  if (k === today) return time
  if (k === tomorrow) return `tomorrow ${time}`
  if (k === yesterday) return `yesterday ${time}`
  const date = new Intl.DateTimeFormat('en-US', { timeZone: tz, weekday: 'short', month: 'short', day: 'numeric' }).format(d)
  return `${date}, ${time}`
}

/** A time in the phone's time zone, e.g. "3:15 PM" or "tomorrow 9:00 AM". */
export function clockTime(iso: string | null | undefined, s: Snapshot | null, now: Date): string {
  return clock(iso, s ?? ({ timeZone: 'UTC' } as Snapshot), now)
}

function secondsSince(iso: string | null | undefined, now: Date): number {
  if (!iso) return 0
  const t = new Date(iso).getTime()
  if (isNaN(t)) return 0
  return Math.max(0, (now.getTime() - t) / 1000)
}

function due(iso: string | null | undefined, now: Date): boolean {
  if (!iso) return false
  const t = new Date(iso).getTime()
  return !isNaN(t) && t <= now.getTime()
}

/** Mirrors the app's effectiveAttentionState: a check time that has passed means Needs You. */
export function effectiveState(item: { state: State; checkAt?: string | null; externalPaused?: boolean }, now: Date): State {
  const isDue = due(item.checkAt, now)
  if ((item.state === 'PROCESSING' || item.state === 'SNOOZED') && isDue) return 'CHECK'
  if (item.state === 'PAUSED' && item.externalPaused && isDue) return 'CHECK'
  return item.state
}

const STATE_WORDS: Record<string, string> = {
  FOCUS: 'Current Focus',
  PROCESSING: 'Working For You',
  CHECK: 'Needs You',
  READY: "When You're Free",
  SNOOZED: 'Snoozed',
  BLOCKED: 'Blocked',
  PAUSED: 'Paused',
  DONE: 'Done',
}

function header(s: Snapshot, now: Date, updatedAt: string): string {
  const generated = new Date(s.generatedAt || updatedAt)
  const lines = [
    `Virlin summary from ${s.device?.model ?? 'the phone'}, uploaded ${ago(generated, now)} ` +
      `(${clock(s.generatedAt, s, now)}). Times are in ${zone(s)}.`,
  ]
  const ageMin = (now.getTime() - generated.getTime()) / 60000
  if (ageMin > 60 * 6) {
    lines.push('Note: this summary is old. The phone may be off or Connect AI agents may be switched off; open Virlin to refresh it.')
  }
  if (s.hiddenProjectCount) lines.push(`${s.hiddenProjectCount} project(s) are hidden from assistants and not included.`)
  if (s.truncated) lines.push('The summary was shortened because the workspace is very large.')
  return lines.join('\n')
}

function projectTitle(s: Snapshot, id: string | null | undefined): string | null {
  if (!id) return null
  return s.projects.find((p) => p.id === id)?.title ?? null
}

function itemLabel(s: Snapshot, it: AttentionItem): string {
  const project = projectTitle(s, it.projectId)
  const parts = [project, it.title].filter(Boolean)
  let label = parts.join(' › ')
  if (it.kind === 'task' && it.taskTitle && it.taskTitle !== it.title) label += ` (task: ${it.taskTitle})`
  return `${label} [${it.id}]`
}

// ------------------------------------------------------------------ focus arithmetic

interface FocusFigures { today: number; week: number; month: number; total: number; live: boolean }

function liveSeconds(s: Snapshot, now: Date): number {
  const f = s.focus
  if (!f?.openPieceStartedAt) return 0
  return secondsSince(f.openPieceStartedAt, now)
}

/** Sums focus for the sessions matching [match], adding the running piece if it matches too. */
function focusFor(s: Snapshot, now: Date, match: (workStreamId: string, taskId: string | null) => boolean): FocusFigures {
  const tz = zone(s)
  const today = dayKey(now, tz)
  const lastDays = (n: number) => {
    const keys = new Set<string>()
    for (let i = 0; i < n; i++) keys.add(dayKey(new Date(now.getTime() - i * 86400000), tz))
    return keys
  }
  const week = lastDays(7)
  const month = lastDays(30)
  const out: FocusFigures = { today: 0, week: 0, month: 0, total: 0, live: false }
  for (const t of s.focusTotals ?? []) {
    if (!match(t.workStreamId, t.taskId ?? null)) continue
    out.total += t.closedSeconds || 0
    for (const [k, v] of Object.entries(t.days ?? {})) {
      if (k === today) out.today += v
      if (week.has(k)) out.week += v
      if (month.has(k)) out.month += v
    }
  }
  const f = s.focus
  const live = liveSeconds(s, now)
  if (f && live > 0) {
    const owner = f.workStreamId ?? f.itemId
    if (match(owner, f.taskId ?? null)) {
      out.total += live; out.today += live; out.week += live; out.month += live
      out.live = true
    }
  }
  return out
}

function streamProject(s: Snapshot, workStreamId: string): string | null {
  const ws = s.workstreams.find((w) => w.id === workStreamId)
  if (ws) return ws.projectId ?? null
  // Standalone project tasks keep their focus under the task's own id.
  return s.tasks.find((t) => t.id === workStreamId)?.projectId ?? null
}

// ------------------------------------------------------------------ name lookup

interface Named { id: string; title: string }

function find<T extends Named>(items: T[], query: string): { hit?: T; choices: T[] } {
  const q = query.trim().toLowerCase()
  if (!q) return { choices: [] }
  const byId = items.find((i) => i.id.toLowerCase() === q)
  if (byId) return { hit: byId, choices: [] }
  const exact = items.filter((i) => i.title.trim().toLowerCase() === q)
  if (exact.length === 1) return { hit: exact[0], choices: [] }
  if (exact.length > 1) return { choices: exact }
  const partial = items.filter((i) => i.title.toLowerCase().includes(q))
  if (partial.length === 1) return { hit: partial[0], choices: [] }
  return { choices: partial }
}

function choiceText(kind: string, query: string, choices: Named[]): string {
  if (choices.length === 0) return `No ${kind} matches "${query}".`
  return `More than one ${kind} matches "${query}". Ask the user which one:\n` +
    choices.slice(0, 15).map((c) => `- ${c.title} [${c.id}]`).join('\n')
}

// ------------------------------------------------------------------ tools

export function renderOverview(s: Snapshot, now: Date, updatedAt: string): string {
  const out: string[] = [header(s, now, updatedAt), '']
  const f = s.focus
  if (f) {
    const live = liveSeconds(s, now)
    const period = (f.periodClosedSeconds || 0) + live
    const owner = f.workStreamId ?? f.itemId
    const total = focusFor(s, now, (ws) => ws === owner)
    const where = [projectTitle(s, f.projectId), f.title].filter(Boolean).join(' › ')
    const task = f.taskTitle && f.taskTitle !== f.title ? ` (task: ${f.taskTitle})` : ''
    out.push(`Current Focus: ${where}${task} [${f.itemId}]`)
    out.push(`  This Focus period: ${duration(period)}` +
      (f.openPieceStartedAt ? ' and counting (Virlin is open on the phone).'
        : s.appOnScreen ? ' (timer paused; it stays the Current Focus until it is resumed).'
        : ' (timer paused because Virlin is not on screen; it continues when the user opens Virlin).'))
    out.push(`  On this WorkStream today: ${duration(total.today)}; in total: ${duration(total.total)}.`)
    if (f.nextAction) out.push(`  Next: ${f.nextAction}`)
  } else if (s.focusHidden) {
    out.push('Current Focus: on something in a project the user hid from assistants.')
  } else {
    out.push('Current Focus: nothing is in Focus right now.')
  }

  const items = (s.attention ?? []).map((it) => ({ it, eff: effectiveState(it, now) }))
  const section = (title: string, list: typeof items, line: (it: AttentionItem) => string) => {
    out.push('')
    out.push(`${title} (${list.length})${list.length ? ':' : ''}`)
    for (const { it } of list.slice(0, 25)) out.push(`- ${line(it)}`)
    if (list.length > 25) out.push(`- …and ${list.length - 25} more`)
  }

  const needs = items.filter((x) => x.eff === 'CHECK').sort((a, b) =>
    (a.it.attentionRank ?? 1e9) - (b.it.attentionRank ?? 1e9))
  section('Needs You', needs, (it) => {
    const why = it.snoozeReason === 'HUMAN_RETURN' ? 'return time reached'
      : it.snoozeReason === 'EXTERNAL_RESULT_READY' ? 'external result ready'
      : it.state === 'CHECK' || it.checkAt ? 'external work to check' : 'needs a look'
    const since = it.checkAt ? `, since ${clock(it.checkAt, s, now)}` : ''
    return `${itemLabel(s, it)}: ${why}${since}${it.nextAction ? `. Next: ${it.nextAction}` : ''}`
  })

  const working = items.filter((x) => x.eff === 'PROCESSING')
  section("Working For You", working, (it) => {
    const running = (it.externalTrackedSeconds ?? 0) + (it.externalPaused ? 0 : secondsSince(it.processingStartedAt, now))
    const who = it.tool ? ` with ${it.tool}` : ''
    const check = it.checkAt ? `, check at ${clock(it.checkAt, s, now)}` : ''
    return `${itemLabel(s, it)}${who}: running ${duration(running)}${check}` +
      (it.waitingFor ? `. Waiting for: ${it.waitingFor}` : '')
  })

  const ready = items.filter((x) => x.eff === 'READY')
  section("When You're Free", ready, (it) => `${itemLabel(s, it)}${it.nextAction ? `. Next: ${it.nextAction}` : ''}`)

  const snoozed = items.filter((x) => x.eff === 'SNOOZED')
  if (snoozed.length) section('Snoozed', snoozed, (it) =>
    `${itemLabel(s, it)}: back at ${clock(it.snoozedUntil ?? it.checkAt, s, now)}`)

  const blocked = items.filter((x) => x.eff === 'BLOCKED')
  if (blocked.length) section('Blocked', blocked, (it) => `${itemLabel(s, it)}${it.blocker ? `: ${it.blocker}` : ''}`)

  const inbox = s.inbox?.length ?? 0
  out.push('')
  out.push(`Inbox: ${inbox} capture${inbox === 1 ? '' : 's'} waiting.`)
  return out.join('\n')
}

export function renderFocusTime(s: Snapshot, now: Date, updatedAt: string, name?: string): string {
  const out: string[] = [header(s, now, updatedAt), '']
  const fmt = (label: string, f: FocusFigures) =>
    `${label}\n  Today: ${duration(f.today)}\n  Last 7 days: ${duration(f.week)}\n  Last 30 days: ${duration(f.month)}\n` +
    `  In total: ${duration(f.total)}${f.live ? '\n  (includes the Focus period running now)' : ''}`

  if (!name || !name.trim()) {
    const owners = new Set<string>()
    for (const t of s.focusTotals ?? []) owners.add(t.workStreamId)
    if (s.focus) owners.add(s.focus.workStreamId ?? s.focus.itemId)
    const rows: { label: string; today: number; total: number }[] = []
    for (const id of owners) {
      const f = focusFor(s, now, (ws) => ws === id)
      if (f.today <= 0) continue
      const ws = s.workstreams.find((w) => w.id === id)
      const task = s.tasks.find((t) => t.id === id)
      const title = ws?.title ?? task?.title ?? id
      const project = projectTitle(s, ws?.projectId ?? task?.projectId)
      rows.push({ label: [project, title].filter(Boolean).join(' › '), today: f.today, total: f.total })
    }
    rows.sort((a, b) => b.today - a.today)
    const sum = rows.reduce((a, r) => a + r.today, 0)
    out.push(`Focused today: ${duration(sum)}${rows.length ? ':' : '.'}`)
    for (const r of rows) out.push(`- ${r.label}: ${duration(r.today)} today (${duration(r.total)} in total)`)
    return out.join('\n')
  }

  const project = find(s.projects, name)
  if (project.hit) {
    const p = project.hit
    const f = focusFor(s, now, (ws) => streamProject(s, ws) === p.id)
    out.push(fmt(`Project ${p.title} [${p.id}]:`, f))
    return out.join('\n')
  }
  const stream = find(s.workstreams, name)
  if (stream.hit) {
    const w = stream.hit
    const f = focusFor(s, now, (ws) => ws === w.id)
    out.push(fmt(`WorkStream ${[projectTitle(s, w.projectId), w.title].filter(Boolean).join(' › ')} [${w.id}]:`, f))
    return out.join('\n')
  }
  const task = find(s.tasks, name)
  if (task.hit) {
    const t = task.hit
    const f = focusFor(s, now, (ws, taskId) => taskId === t.id || ws === t.id)
    out.push(fmt(`Task ${t.title} [${t.id}]:`, f))
    return out.join('\n')
  }
  const choices = [...project.choices, ...stream.choices, ...task.choices]
  out.push(choiceText('project, WorkStream or task', name, choices))
  return out.join('\n')
}

export function renderProjects(s: Snapshot, now: Date, updatedAt: string): string {
  const out: string[] = [header(s, now, updatedAt), '', `Projects (${s.projects.length}):`]
  for (const p of s.projects) {
    const open = s.workstreams.filter((w) => w.projectId === p.id && w.state !== 'DONE').length
    const progress = p.progressPercent == null ? '' : `, ${p.progressPercent}% done`
    const status = p.status && p.status !== 'ACTIVE' ? `, ${p.status.toLowerCase()}` : ''
    out.push(`- ${p.title} [${p.id}]: ${open} open WorkStream${open === 1 ? '' : 's'}${progress}${status}`)
  }
  return out.join('\n')
}

export function renderWorkstreams(
  s: Snapshot, now: Date, updatedAt: string, projectQuery?: string, includeDone = false,
): string {
  const out: string[] = [header(s, now, updatedAt), '']
  let list = s.workstreams
  if (projectQuery && projectQuery.trim()) {
    const p = find(s.projects, projectQuery)
    if (!p.hit) {
      out.push(choiceText('project', projectQuery, p.choices))
      return out.join('\n')
    }
    list = list.filter((w) => w.projectId === p.hit!.id)
    out.push(`WorkStreams in ${p.hit.title}:`)
  } else {
    out.push('WorkStreams:')
  }
  if (!includeDone) list = list.filter((w) => w.state !== 'DONE')
  if (list.length === 0) out.push('- none')
  for (const w of list.slice(0, 200)) {
    const eff = effectiveState({ state: w.state, checkAt: w.checkAt }, now)
    const bits = [STATE_WORDS[eff] ?? eff]
    if (w.mode) bits.push(w.mode === 'EXTERNAL' ? 'external' : 'human')
    if (eff === 'PROCESSING' && w.checkAt) bits.push(`check at ${clock(w.checkAt, s, now)}`)
    if (eff === 'SNOOZED') bits.push(`back at ${clock(w.snoozedUntil ?? w.checkAt, s, now)}`)
    if (eff === 'BLOCKED' && w.blocker) bits.push(`blocked: ${w.blocker}`)
    const project = projectQuery ? null : projectTitle(s, w.projectId)
    out.push(`- ${[project, w.title].filter(Boolean).join(' › ')} [${w.id}]: ${bits.join(', ')}`)
  }
  if (list.length > 200) out.push(`- …and ${list.length - 200} more`)
  return out.join('\n')
}

export function renderWorkstream(s: Snapshot, now: Date, updatedAt: string, query: string): string {
  const out: string[] = [header(s, now, updatedAt), '']
  const r = find(s.workstreams, query)
  if (!r.hit) {
    out.push(choiceText('WorkStream', query, r.choices))
    return out.join('\n')
  }
  const w = r.hit
  const eff = effectiveState({ state: w.state, checkAt: w.checkAt }, now)
  out.push(`${[projectTitle(s, w.projectId), w.title].filter(Boolean).join(' › ')} [${w.id}]`)
  out.push(`State: ${STATE_WORDS[eff] ?? eff}${w.mode ? ` (${w.mode === 'EXTERNAL' ? 'external' : 'human'} work)` : ''}`)
  if (w.tool) out.push(`Tool: ${w.tool}`)
  if (w.nextAction) out.push(`Next: ${w.nextAction}`)
  if (w.waitingFor) out.push(`Waiting for: ${w.waitingFor}`)
  if (w.blocker) out.push(`Blocker: ${w.blocker}`)
  if (w.checkAt && eff !== 'DONE') out.push(`Check time: ${clock(w.checkAt, s, now)}`)
  const f = focusFor(s, now, (ws) => ws === w.id)
  out.push(`Focus: ${duration(f.today)} today, ${duration(f.total)} in total`)

  const tasks = s.tasks.filter((t) => t.workStreamId === w.id)
  const byParent = new Map<string | null, typeof tasks>()
  for (const t of tasks) {
    const k = t.parentTaskId && tasks.some((x) => x.id === t.parentTaskId) ? t.parentTaskId : null
    if (!byParent.has(k)) byParent.set(k, [])
    byParent.get(k)!.push(t)
  }
  for (const l of byParent.values()) l.sort((a, b) => (a.order ?? 0) - (b.order ?? 0))
  out.push('')
  out.push(tasks.length ? `Tasks (${tasks.length}):` : 'Tasks: none')
  let printed = 0
  const walk = (parent: string | null, depth: number) => {
    for (const t of byParent.get(parent) ?? []) {
      if (printed >= 300) return
      printed++
      const mark = t.status === 'DONE' ? '[x]' : t.status === 'CANCELLED' ? '[-]' : '[ ]'
      const current = t.id === w.activeTaskId ? ' ← current task' : ''
      const dueText = t.dueAt ? `, due ${clock(t.dueAt, s, now)}` : ''
      const est = t.estimateMinutes ? `, estimate ${duration(t.estimateMinutes * 60)}` : ''
      out.push(`${'  '.repeat(depth)}${mark} ${t.title} [${t.id}]${dueText}${est}${current}`)
      walk(t.id, depth + 1)
    }
  }
  walk(null, 0)
  if (tasks.length > printed) out.push(`…and ${tasks.length - printed} more tasks`)
  return out.join('\n')
}

export function renderInbox(s: Snapshot, now: Date, updatedAt: string): string {
  const out: string[] = [header(s, now, updatedAt), '', `Inbox (${s.inbox.length}):`]
  for (const c of s.inbox.slice(0, 100)) {
    out.push(`- ${c.type.toLowerCase()}: ${c.title} [${c.id}]${c.createdAt ? `, ${clock(c.createdAt, s, now)}` : ''}`)
  }
  if (s.inbox.length > 100) out.push(`- …and ${s.inbox.length - 100} more`)
  return out.join('\n')
}
