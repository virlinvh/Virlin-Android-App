# Agent control (remote assistants) — phase 1, read only

Requested by the user on 2026-12-22 ("Start phase 1" of the plan doc *Virlin agent control: backend and
MCP plan*). Assistants such as Claude can READ the user's Virlin day through an MCP connector. Nothing
remote can change Virlin data yet; write tools arrive in phase 2 through the existing
`VirlinCommand → CommandResolver → CommandExecutor → VirlinActions` path.

## Pieces

| Piece | Where | Notes |
|---|---|---|
| Supabase project `virlin-agent` (ref `cfpxsuwkohrtzyohqkby`, ap-south-1, free plan) | user's Supabase org | Schema record: `supabase/migrations/20261222060000_agent_phase1_read.sql` |
| MCP server | Edge Function `mcp`, `https://cfpxsuwkohrtzyohqkby.supabase.co/functions/v1/mcp` | Source `supabase/functions/mcp/` (`server.ts` core, `render.ts` snapshot → text). Deployed with JWT verification off; it verifies tokens itself via `/auth/v1/user`. |
| Consent page | `supabase/consent/index.html` | Static page the OAuth 2.1 server sends the user to (Site URL + Authorization Path). Needs a static host. |
| Phone side | `platform/agent/` | `AgentLink` (state + sign-in + publishing), `AgentCloud` (public config, HTTP, Supabase Auth PKCE), `AgentSessionStore` (Keystore-encrypted session), `AgentSnapshotBuilder` (read-only projection), `AgentSnapshotWorker` (WorkManager). UI: `ui/apps/ConnectAgentsScreen.kt`, reached from Apps → Settings. |

## Rules

- The phone is the only writer of Virlin data. `AgentSnapshotBuilder` only reads repository state.
- Only public values are in the app: project URL and publishable key. No secret/service-role key in the
  repo, the app or chat.
- RLS: an assistant token carries `client_id`; the phone session does not (`private.is_owner_session()`).
  Assistants may only SELECT `state_snapshot` and INSERT `audit_log` (actor is stamped server-side).
  Only the owner session writes `devices` / `state_snapshot`. Nobody updates or deletes `audit_log`.
- One owner: a trigger on `auth.users` refuses every sign-up after the first account.
- Snapshot schema 1 holds titles, states and timestamps only: no note text, no file contents, no link
  addresses. Hidden projects (user-chosen) and everything under them are left out entirely.
- Elapsed time is sent as timestamps (`focus.openPieceStartedAt`, `processingStartedAt`) plus closed
  totals; the server computes live values. The Focus timer runs only while Virlin is on screen
  (`FocusAutoPause`), so the summary is re-uploaded a few seconds after the app leaves the foreground.
- Turning the switch off deletes the summary row; Sign out also removes the device row and the session.
- The session file `virlin_agent_link.xml` is excluded from cloud backup and device transfer.

## Snapshot contract

Written by `AgentSnapshotBuilder.build` (Kotlin) and read by `render.ts` (TypeScript). Change both
together and bump `schema` when a field changes meaning.

## Testing

- `app/src/test/.../platform/agent/AgentSnapshotBuilderTest.kt` (Robolectric), run in CI on the agent branch.
- MCP server: a local Node harness drives `handleRequest` with a fake Supabase (`node --experimental-strip-types`),
  covering 401 + `WWW-Authenticate`, protected-resource metadata, `initialize`, `tools/list`, every tool.
