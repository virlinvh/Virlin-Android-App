// Virlin MCP server, phase 1 (read only).
//
// Runtime-neutral core: the Deno entry (index.ts) and the local Node test harness both call
// handleRequest(). Assistants sign in through Supabase Auth's OAuth 2.1 server; every database
// read runs with the caller's own token, so row-level security decides what they can see.
// Nothing here can change Virlin data: the phone is the only writer.

import { McpServer } from '@modelcontextprotocol/sdk/server/mcp.js'
import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js'
import { z } from 'zod'
import {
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
}

const SERVER_NAME = 'virlin'
const SERVER_VERSION = '0.1.0'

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
        'Virlin is the user\'s attention manager on their Android phone. These tools read the latest ' +
        'summary the phone uploaded (projects, WorkStreams, tasks, timers, Inbox titles). They cannot ' +
        'change anything yet. Always mention how old the summary is when it is more than a few minutes old. ' +
        'Times are shown in the phone\'s time zone.',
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
