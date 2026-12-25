// Virlin MCP server, phase 1 (read) and phase 2 (timer control).
//
// Runtime-neutral core: the Deno entry (index.ts) and the local Node test harness both call
// handleRequest(). Assistants sign in through Supabase Auth's OAuth 2.1 server; every database
// call runs with the caller's own token, so row-level security decides what they can see.
// Nothing here changes Virlin data directly: write tools leave a typed command row in
// agent_commands, and the phone runs it with Virlin's own command engine, then reports back.

import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js'
import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js'
import { z } from 'zod'
import {
  clockTime,
  renderFocusTime,
  renderInbox,
  renderOverview,
  renderProjects,
  renderWorkstream,
  renderWorkstreams,
  type Snapshot,
} from './render.ts'

export interface Config {
  /** Public project URL, e.g. https://<ref>.supabase.co */
  supabaseUrl: string
  /** Publishable (anon) key. Safe to embed; RLS does the protecting. */
  anonKey: string
  /** Injected for tests. */
  fetchImpl?: typeof fetch
  now?: () => Date
  /** Injected for tests: command wait, poll interval and sleep. */
  waitMs?: number
  pollMs?: number
  sleep?: (ms: number) => Promise<void>
}

const SERVER_NAME = 'virlin'
const SERVER_VERSION = '0.2.0'

function resourceUrl(cfg: Config) {
  return `${cfg.supabaseUrl}/functions/v1/mcp`
}
function metadataUrl(cfg: Config) {
  return `${resourceUrl(cfg)}/.well-known/oauth-protected-resource`
}

const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
  'Access-Control-Allow-Headers':
    'authorization, content-type, accept, mcp-protocol-version, mcp-session-id, last-event-id',
  'Access-Control-Expose-Headers': 'WWW-Authenticate, mcp-session-id',
}

function json(body: unknown, status = 200, extra: Record<string, string> = {}) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...CORS, ...extra },
  })
}

function unauthorized(cfg: Config, error?: string) {
  const parts = [`Bearer resource_metadata="${metadataUrl(cfg)}"`]
  if (error) parts.push(`error="${error}"`)
  return json(
    { error: error ?? 'unauthorized', error_description: 'Sign in to Virlin to use this connector.' },
    401,
    { 'WWW-Authenticate': parts.join(', ') },
  )
}

/** The path after the function name, so the code works behind /functions/v1/mcp and /mcp. */
function subPath(url: URL): string {
  let p = url.pathname
  for (const prefix of ['/functions/v1/mcp', '/mcp']) {
    if (p === prefix) return '/'
    if (p.startsWith(prefix + '/')) return p.slice(prefix.length)
  }
  return p || '/'
}

interface Caller {
  token: string
  userId: string
  clientId: string | null
}

function decodeClaims(token: string): Record<string, unknown> | null {
  try {
    const part = token.split('.')[1]
    if (!part) return null
    const b64 = part.replace(/-/g, '+').replace(/_/g, '/')
    const padded = b64 + '='.repeat((4 - (b64.length % 4)) % 4)
    return JSON.parse(atob(padded))
  } catch {
    return null
  }
}

async function authenticate(req: Request, cfg: Config): Promise<Caller | null> {
  const header = req.headers.get('authorization') ?? ''
  const match = /^Bearer\s+(.+)$/i.exec(header)
  if (!match) return null
  const token = match[1].trim()
  const claims = decodeClaims(token)
  if (!claims || typeof claims.sub !== 'string') return null
  // Supabase Auth checks the signature, expiry and that the session is still alive.
  const f = cfg.fetchImpl ?? fetch
  const res = await f(`${cfg.supabaseUrl}/auth/v1/user`, {
    headers: { apikey: cfg.anonKey, Authorization: `Bearer ${token}` },
  })
  if (!res.ok) return null
  const user = await res.json().catch(() => null) as { id?: string } | null
  if (!user?.id || user.id !== claims.sub) return null
  const clientId = typeof claims.client_id === 'string' ? claims.client_id : null
  return { token, userId: user.id, clientId }
}

interface SnapshotRow {
  payload: Snapshot
  as_of: string
  updated_at: string
  version: number
}

async function loadSnapshot(cfg: Config, caller: Caller): Promise<SnapshotRow | null> {
  const f = cfg.fetchImpl ?? fetch
  const res = await f(
    `${cfg.supabaseUrl}/rest/v1/state_snapshot?select=payload,as_of,updated_at,version&limit=1`,
    { headers: { apikey: cfg.anonKey, Authorization: `Bearer ${caller.token}`, Accept: 'application/json' } },
  )
  if (!res.ok) throw new Error(`Could not read the Virlin summary (${res.status}).`)
  const rows = await res.json() as SnapshotRow[]
  return rows[0] ?? null
}

async function audit(cfg: Config, caller: Caller, action: string, detail: Record<string, unknown>) {
  const f = cfg.fetchImpl ?? fetch
  try {
    await f(`${cfg.supabaseUrl}/rest/v1/audit_log`, {
      method: 'POST',
      headers: {
        apikey: cfg.anonKey,
        Authorization: `Bearer ${caller.token}`,
        'Content-Type': 'application/json',
        Prefer: 'return=minimal',
      },
      body: JSON.stringify({ action, detail }),
    })
  } catch {
    // The log is best effort; a failed log line never blocks a read.
  }
}

// ------------------------------------------------------------------ phase 2: commands

export interface CommandRow {
  id: string
  kind: string
  status: string
  result: { message?: string; choices?: { value: string; title: string; subtitle?: string; kind?: string }[]; choice_field?: string; more_choices?: number } | null
  created_at: string
  expires_at: string
  claimed_at?: string | null
  finished_at?: string | null
}

const COMMAND_COLUMNS = 'id,kind,status,result,created_at,expires_at,claimed_at,finished_at'
/** How long a write tool waits for the phone before answering "queued". */
const WAIT_MS = 20_000
const POLL_MS = 1_000

function restHeaders(cfg: Config, caller: Caller, extra: Record<string, string> = {}) {
  return { apikey: cfg.anonKey, Authorization: `Bearer ${caller.token}`, Accept: 'application/json', ...extra }
}

async function queueCommand(cfg: Config, caller: Caller, kind: string, args: Record<string, unknown>): Promise<CommandRow> {
  const f = cfg.fetchImpl ?? fetch
  const res = await f(`${cfg.supabaseUrl}/rest/v1/agent_commands?select=${COMMAND_COLUMNS}`, {
    method: 'POST',
    headers: restHeaders(cfg, caller, { 'Content-Type': 'application/json', Prefer: 'return=representation' }),
    body: JSON.stringify({ kind, args }),
  })
  if (!res.ok) {
    const body = await res.text().catch(() => '')
    if (/Too many Virlin commands/.test(body)) throw new Error('Too many Virlin commands in a minute. Wait a moment and try again.')
    throw new Error(`Could not send the command to Virlin (${res.status}).`)
  }
  const rows = await res.json() as CommandRow[]
  if (!rows[0]) throw new Error('Could not send the command to Virlin.')
  return rows[0]
}

async function readCommand(cfg: Config, caller: Caller, id: string): Promise<CommandRow | null> {
  if (!/^[0-9a-f-]{36}$/i.test(id)) return null
  const f = cfg.fetchImpl ?? fetch
  const res = await f(`${cfg.supabaseUrl}/rest/v1/agent_commands?select=${COMMAND_COLUMNS}&id=eq.${id}&limit=1`, {
    headers: restHeaders(cfg, caller),
  })
  if (!res.ok) throw new Error(`Could not read the command (${res.status}).`)
  const rows = await res.json() as CommandRow[]
  return rows[0] ?? null
}

async function waitForCommand(cfg: Config, caller: Caller, row: CommandRow): Promise<CommandRow> {
  const sleep = cfg.sleep ?? ((ms: number) => new Promise((r) => setTimeout(r, ms)))
  const deadline = Date.now() + (cfg.waitMs ?? WAIT_MS)
  let current = row
  while (current.status === 'pending' || current.status === 'claimed') {
    if (Date.now() >= deadline) break
    await sleep(cfg.pollMs ?? POLL_MS)
    current = (await readCommand(cfg, caller, row.id)) ?? current
  }
  return current
}

/** What the assistant reads after a write tool, or from virlin_command_status. */
export function renderCommand(row: CommandRow, tool: string, snapshot: Snapshot | null, now: Date): string {
  const msg = row.result?.message?.trim().replace(/[.\s]+$/, '')
  const idLine = `(command ${row.id})`
  switch (row.status) {
    case 'done':
      return `Done on the phone: ${msg ?? 'finished'}. ${idLine}`
    case 'rejected':
      return `Virlin did not do it: ${msg ?? 'the phone refused this command'}. Nothing was changed. ${idLine}`
    case 'failed':
      return `It failed on the phone: ${msg ?? 'unknown error'}. ${idLine}`
    case 'needs_choice': {
      const choices = row.result?.choices ?? []
      const field = row.result?.choice_field ?? 'target'
      const lines = [`Virlin needs a choice: ${msg ?? 'which one?'} Nothing was changed yet.`]
      if (choices.length) {
        lines.push(`Ask the user which one they mean, then call ${tool} again with ${field} set to the chosen value:`)
        for (const c of choices) {
          const detail = [c.kind, c.subtitle].filter(Boolean).join(', ')
          lines.push(`- ${c.title}${detail ? ` (${detail})` : ''}: ${field} = "${c.value}"`)
        }
        if (row.result?.more_choices) lines.push(`(${row.result.more_choices} more match; ask the user to be more specific.)`)
      }
      lines.push(idLine)
      return lines.join('\n')
    }
    case 'expired':
      return `This command expired: ${msg ?? 'Virlin was not open on the phone within 15 minutes, so it was dropped'}. Nothing was changed. ${idLine}`
    case 'cancelled':
      return `This command was cancelled before it ran. Nothing was changed. ${idLine}`
    case 'claimed':
      return `The phone picked this up and is running it now. Check the result with virlin_command_status. ${idLine}`
    default: {
      const until = clockTime(row.expires_at, snapshot, now)
      return `Queued, not run yet: Virlin does not seem to be open on the phone right now. It runs as soon as ` +
        `the user opens Virlin${until ? `, if that happens before ${until}` : ' within 15 minutes'}; after that it is dropped. ` +
        `Tell the user to open Virlin on the phone. Check the result with virlin_command_status, or stop it with virlin_cancel_command. ${idLine}`
    }
  }
}

const NO_SUMMARY =
  'Virlin has not uploaded a summary yet. Open Virlin on the phone, go to Apps → Settings → ' +
  'Connect AI agents, sign in with Google and turn the switch on. The summary uploads within a few seconds.'

function text(t: string) {
  return { content: [{ type: 'text' as const, text: t }] }
}

function buildServer(cfg: Config, caller: Caller) {
  const server = new McpServer(
    { name: SERVER_NAME, version: SERVER_VERSION },
    {
      instructions:
        'Virlin is the user\'s attention manager on their Android phone. The read tools answer from the latest ' +
        'summary the phone uploaded (projects, WorkStreams, tasks, timers, Inbox titles). Always mention how old ' +
        'the summary is when it is more than a few minutes old. Times are shown in the phone\'s time zone. ' +
        'The timer tools (start, pause, resume, stop, pause all, resume all) send a command that the phone runs ' +
        'only while Virlin is open on it; a command that waits more than 15 minutes is dropped. Report the result ' +
        'in plain words. When a tool says Virlin needs a choice, ask the user and call the same tool again with ' +
        'the chosen value; never pick for them. Only one thing can be in Focus at a time: starting a timer sets the ' +
        'current Focus aside with its time saved. External work has no Focus timer; it shows in Working For You.',
    },
  )
  const now = () => (cfg.now ? cfg.now() : new Date())
  let cached: SnapshotRow | null | undefined
  const snapshot = async () => {
    if (cached === undefined) cached = await loadSnapshot(cfg, caller)
    return cached
  }
  const run = async (tool: string, args: Record<string, unknown>, render: (s: SnapshotRow) => string) => {
    const row = await snapshot()
    await audit(cfg, caller, tool, args)
    if (!row) return text(NO_SUMMARY)
    return text(render(row))
  }
  const readOnly = { readOnlyHint: true, destructiveHint: false, idempotentHint: true, openWorldHint: false }

  server.registerTool(
    'virlin_overview',
    {
      title: 'What is on my plate',
      description:
        'The Now screen: Current Focus with its timer, Needs You, Working For You, When You\'re Free, ' +
        'plus what is snoozed or blocked. Use this first for questions like "what\'s on my plate?".',
      inputSchema: {},
      annotations: { title: 'What is on my plate', ...readOnly },
    },
    async () => run('virlin_overview', {}, (s) => renderOverview(s.payload, now(), s.updated_at)),
  )

  server.registerTool(
    'virlin_focus_time',
    {
      title: 'Focus time',
      description:
        'How much focused time the user spent on a project, WorkStream or task: today, the last 7 days, ' +
        'the last 30 days and in total, including a Focus period that is running now. Use it for ' +
        'questions like "how long have I been on Skills Lab?". Leave name empty for today\'s totals by WorkStream.',
      inputSchema: {
        name: z.string().max(200).optional().describe('Project, WorkStream or task name, or its id'),
      },
      annotations: { title: 'Focus time', ...readOnly },
    },
    async ({ name }) =>
      run('virlin_focus_time', { name: name ?? null }, (s) => renderFocusTime(s.payload, now(), s.updated_at, name)),
  )

  server.registerTool(
    'virlin_list_projects',
    {
      title: 'List projects',
      description: 'All Virlin projects with progress and how many open WorkStreams each has.',
      inputSchema: {},
      annotations: { title: 'List projects', ...readOnly },
    },
    async () => run('virlin_list_projects', {}, (s) => renderProjects(s.payload, now(), s.updated_at)),
  )

  server.registerTool(
    'virlin_list_workstreams',
    {
      title: 'List WorkStreams',
      description:
        'Open WorkStreams with their state (Focus, Needs You, Working For You, Ready, Snoozed, Blocked, Paused), ' +
        'mode (human or external), project and next check time. Optionally only one project.',
      inputSchema: {
        project: z.string().max(200).optional().describe('Project name or id to filter by'),
        include_done: z.boolean().optional().describe('Also list finished WorkStreams'),
      },
      annotations: { title: 'List WorkStreams', ...readOnly },
    },
    async ({ project, include_done }) =>
      run('virlin_list_workstreams', { project: project ?? null }, (s) =>
        renderWorkstreams(s.payload, now(), s.updated_at, project, include_done ?? false)),
  )

  server.registerTool(
    'virlin_get_workstream',
    {
      title: 'Open a WorkStream',
      description: 'One WorkStream in detail: its state, next action, current task and its full task tree.',
      inputSchema: {
        name: z.string().min(1).max(200).describe('WorkStream name or id'),
      },
      annotations: { title: 'Open a WorkStream', ...readOnly },
    },
    async ({ name }) =>
      run('virlin_get_workstream', { name }, (s) => renderWorkstream(s.payload, now(), s.updated_at, name)),
  )

  server.registerTool(
    'virlin_list_inbox',
    {
      title: 'Inbox',
      description: 'Captures waiting in the Virlin Inbox (notes, prompts, links): titles and types only.',
      inputSchema: {},
      annotations: { title: 'Inbox', ...readOnly },
    },
    async () => run('virlin_list_inbox', {}, (s) => renderInbox(s.payload, now(), s.updated_at)),
  )

  // ---------------------------------------------------------------- phase 2: timer control
  const write = { readOnlyHint: false, destructiveHint: false, idempotentHint: false, openWorldHint: false }
  const command = async (tool: string, kind: string, args: Record<string, unknown>) => {
    const clean = Object.fromEntries(Object.entries(args).filter(([, v]) => v !== undefined && v !== null && v !== ''))
    let row: CommandRow
    try {
      row = await queueCommand(cfg, caller, kind, clean)
    } catch (e) {
      return text(e instanceof Error ? e.message : 'Could not send the command to Virlin.')
    }
    await audit(cfg, caller, tool, { ...clean, command: row.id })
    const final = await waitForCommand(cfg, caller, row)
    const snap = await snapshot().catch(() => null)
    return text(renderCommand(final, tool, snap?.payload ?? null, now()))
  }

  server.registerTool(
    'virlin_start_timer',
    {
      title: 'Start a timer',
      description:
        'Start the Focus timer on a task or WorkStream (by name, or the id shown in brackets by the read tools). ' +
        'For a WorkStream it starts on its current task, or the next open task. Whatever was in Focus before is set ' +
        'aside with its time saved. Runs on the phone while Virlin is open.',
      inputSchema: {
        target: z.string().min(1).max(200).describe('Task or WorkStream name, its id, or a value Virlin offered as a choice'),
      },
      annotations: { title: 'Start a timer', ...write },
    },
    async ({ target }) => command('virlin_start_timer', 'start_timer', { target }),
  )

  server.registerTool(
    'virlin_pause_timer',
    {
      title: 'Pause the Focus timer',
      description:
        'Pause the timer of the current Focus. It stays the Current Focus; use virlin_resume_timer to continue. ' +
        'To pause every running timer, including external work, use virlin_pause_all_timers.',
      inputSchema: {},
      annotations: { title: 'Pause the Focus timer', ...write },
    },
    async () => command('virlin_pause_timer', 'pause_timer', {}),
  )

  server.registerTool(
    'virlin_resume_timer',
    {
      title: 'Resume the Focus timer',
      description: 'Continue the paused timer of the current Focus. Timers paused with pause-all come back with virlin_resume_all_timers.',
      inputSchema: {},
      annotations: { title: 'Resume the Focus timer', ...write },
    },
    async () => command('virlin_resume_timer', 'resume_timer', {}),
  )

  server.registerTool(
    'virlin_stop_timer',
    {
      title: 'Stop the Focus timer',
      description:
        'Stop the timer of the current Focus: the item leaves Focus and waits as Ready, with its time saved. ' +
        'Optionally say when to bring it back, and Virlin reminds the user then. This is not "complete".',
      inputSchema: {
        back: z.string().max(80).optional()
          .describe('When to bring it back, e.g. "in 20 minutes", "until 3 PM", "tomorrow morning", "Monday at 9 AM"'),
      },
      annotations: { title: 'Stop the Focus timer', ...write },
    },
    async ({ back }) => command('virlin_stop_timer', 'stop_timer', { back }),
  )

  server.registerTool(
    'virlin_pause_all_timers',
    {
      title: 'Pause all timers',
      description:
        'Pause every running timer at once, human Focus and external work alike, like the pause-all button in Virlin. ' +
        'Time so far is saved. Optionally only one project.',
      inputSchema: {
        project: z.string().max(200).optional().describe('Project name or id; leave empty for all projects'),
      },
      annotations: { title: 'Pause all timers', ...write },
    },
    async ({ project }) => command('virlin_pause_all_timers', 'pause_all_timers', { project }),
  )

  server.registerTool(
    'virlin_resume_all_timers',
    {
      title: 'Resume all timers',
      description: 'Resume the timers that pause-all paused. Optionally only one project.',
      inputSchema: {
        project: z.string().max(200).optional().describe('Project name or id; leave empty for all projects'),
      },
      annotations: { title: 'Resume all timers', ...write },
    },
    async ({ project }) => command('virlin_resume_all_timers', 'resume_all_timers', { project }),
  )

  server.registerTool(
    'virlin_command_status',
    {
      title: 'Command status',
      description: 'What happened to a command sent earlier with a timer tool (use the command id from its answer).',
      inputSchema: { id: z.string().min(36).max(36).describe('The command id') },
      annotations: { title: 'Command status', ...readOnly },
    },
    async ({ id }) => {
      const row = await readCommand(cfg, caller, id)
      if (!row) return text('No command with that id.')
      const snap = await snapshot().catch(() => null)
      return text(renderCommand(row, 'the same tool', snap?.payload ?? null, now()))
    },
  )

  server.registerTool(
    'virlin_cancel_command',
    {
      title: 'Cancel a command',
      description: 'Cancel a timer command that has not run on the phone yet.',
      inputSchema: { id: z.string().min(36).max(36).describe('The command id') },
      annotations: { title: 'Cancel a command', ...write, idempotentHint: true },
    },
    async ({ id }) => {
      if (!/^[0-9a-f-]{36}$/i.test(id)) return text('No command with that id.')
      const f = cfg.fetchImpl ?? fetch
      const res = await f(`${cfg.supabaseUrl}/rest/v1/rpc/cancel_agent_command`, {
        method: 'POST',
        headers: restHeaders(cfg, caller, { 'Content-Type': 'application/json' }),
        body: JSON.stringify({ p_id: id }),
      })
      if (!res.ok) return text(`Could not cancel it (${res.status}).`)
      await audit(cfg, caller, 'virlin_cancel_command', { command: id })
      const row = await readCommand(cfg, caller, id)
      if (!row) return text('No command with that id.')
      const snap = await snapshot().catch(() => null)
      return text(renderCommand(row, 'the same tool', snap?.payload ?? null, now()))
    },
  )

  return server
}

export async function handleRequest(req: Request, cfg: Config): Promise<Response> {
  const url = new URL(req.url)
  const path = subPath(url)

  if (req.method === 'OPTIONS') return new Response(null, { status: 204, headers: CORS })

  if (path.startsWith('/.well-known/oauth-protected-resource')) {
    return json({
      resource: resourceUrl(cfg),
      authorization_servers: [`${cfg.supabaseUrl}/auth/v1`],
      bearer_methods_supported: ['header'],
      resource_name: 'Virlin',
      resource_documentation: 'https://github.com/virlinvh/Virlin-Android-App',
    })
  }
  if (path.startsWith('/.well-known/oauth-authorization-server')) {
    // Some clients look here first. Point them at Supabase Auth's own document.
    return Response.redirect(`${cfg.supabaseUrl}/.well-known/oauth-authorization-server/auth/v1`, 302)
  }
  if (path !== '/' && path !== '') return json({ error: 'not_found' }, 404)

  if (req.method !== 'POST') {
    // Stateless server: no standalone event stream and no sessions to delete.
    return json({ error: 'method_not_allowed' }, 405, { Allow: 'POST, OPTIONS' })
  }

  const caller = await authenticate(req, cfg)
  if (!caller) {
    const hasToken = /^Bearer\s+/i.test(req.headers.get('authorization') ?? '')
    return unauthorized(cfg, hasToken ? 'invalid_token' : undefined)
  }

  const server = buildServer(cfg, caller)
  const transport = new WebStandardStreamableHTTPServerTransport({
    sessionIdGenerator: undefined,
    enableJsonResponse: true,
  })
  await server.connect(transport)
  try {
    const res = await transport.handleRequest(req)
    const headers = new Headers(res.headers)
    for (const [k, v] of Object.entries(CORS)) headers.set(k, v)
    return new Response(res.body, { status: res.status, headers })
  } finally {
    // Stateless: close after the reply is produced (JSON mode resolves fully before returning).
    queueMicrotask(() => {
      transport.close().catch(() => {})
      server.close().catch(() => {})
    })
  }
}
