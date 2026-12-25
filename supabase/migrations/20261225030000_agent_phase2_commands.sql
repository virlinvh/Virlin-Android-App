-- Applied to Supabase project cfpxsuwkohrtzyohqkby (virlin-agent) on 2026-12-25 as "agent_phase2_commands".
-- Kept here as the record of the schema; the live database is the source of truth.
-- Virlin agent control, phase 2 (timers). Additive only.
--
-- An assistant leaves a typed command row; the phone (owner session) claims it once, runs it
-- through Virlin's own command engine and writes the outcome. Assistants can insert, read and
-- cancel their own pending rows; only the phone can claim or finish one. Rows expire 15 minutes
-- after they are sent, so an old command never fires late.

create table public.agent_commands (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  -- OAuth client id of the assistant, or 'owner'. Stamped by the trigger, never by the caller.
  actor text not null default 'owner',
  kind text not null check (kind in (
    'start_timer', 'pause_timer', 'resume_timer', 'stop_timer', 'pause_all_timers', 'resume_all_timers')),
  args jsonb not null default '{}'::jsonb check (jsonb_typeof(args) = 'object' and pg_column_size(args) < 2048),
  status text not null default 'pending' check (status in (
    'pending', 'claimed', 'done', 'rejected', 'failed', 'needs_choice', 'cancelled', 'expired')),
  result jsonb check (result is null or pg_column_size(result) < 8192),
  claimed_by text check (char_length(claimed_by) <= 64),
  created_at timestamptz not null default now(),
  expires_at timestamptz not null default now() + interval '15 minutes',
  claimed_at timestamptz,
  finished_at timestamptz
);
create index agent_commands_user_status on public.agent_commands (user_id, status, created_at);
alter table public.agent_commands enable row level security;

create or replace function private.stamp_agent_command()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
  recent int;
begin
  new.user_id := auth.uid();
  if new.user_id is null then raise exception 'Not signed in.'; end if;
  new.actor := coalesce(auth.jwt() ->> 'client_id', 'owner');
  new.status := 'pending';
  new.result := null;
  new.claimed_by := null;
  new.created_at := now();
  new.expires_at := now() + interval '15 minutes';
  new.claimed_at := null;
  new.finished_at := null;
  -- At most 30 commands a minute per assistant.
  select count(*) into recent from public.agent_commands
    where user_id = new.user_id and actor = new.actor and created_at > now() - interval '1 minute';
  if recent >= 30 then raise exception 'Too many Virlin commands in a minute. Wait a moment and try again.'; end if;
  return new;
end;
$$;
create trigger agent_commands_stamp before insert on public.agent_commands
  for each row execute function private.stamp_agent_command();

create policy "Owner and assistants read their commands" on public.agent_commands for select to authenticated
  using (user_id = (select auth.uid()));
create policy "Owner and assistants queue commands" on public.agent_commands for insert to authenticated
  with check (user_id = (select auth.uid()));
-- No update or delete policy: rows change only through the functions below.

revoke all on public.agent_commands from anon;
revoke update, delete, truncate on public.agent_commands from authenticated;

-- Phone only: hand out every waiting command once (pending -> claimed), oldest first, and mark
-- pending rows past their expiry as expired. Returns the claimed rows with the assistant's name.
create or replace function public.claim_agent_commands(p_device_key text)
returns table (id uuid, actor text, actor_name text, kind text, args jsonb, created_at timestamptz, expires_at timestamptz)
language plpgsql security definer set search_path = '' as $$
#variable_conflict use_column
declare
  uid uuid := auth.uid();
begin
  if uid is null or not private.is_owner_session() then
    raise exception 'Only the Virlin app on your phone can run commands.';
  end if;
  update public.agent_commands c set status = 'expired', finished_at = now(),
         result = jsonb_build_object('message', 'Virlin was not open on the phone within 15 minutes, so this was dropped.')
    where c.user_id = uid and c.status = 'pending' and c.expires_at <= now();
  return query
    with picked as (
      select c.id from public.agent_commands c
        where c.user_id = uid and c.status = 'pending' and c.expires_at > now()
        order by c.created_at
        limit 20
        for update skip locked
    ), claimed as (
      update public.agent_commands c set status = 'claimed', claimed_at = now(), claimed_by = left(p_device_key, 64)
        from picked where c.id = picked.id
        returning c.id, c.actor, c.kind, c.args, c.created_at, c.expires_at
    )
    select cl.id, cl.actor, oc.client_name::text, cl.kind, cl.args, cl.created_at, cl.expires_at
      from claimed cl
      left join auth.oauth_clients oc on oc.id::text = cl.actor
      order by cl.created_at;
end;
$$;

-- Phone only: report the outcome of a command it claimed.
create or replace function public.finish_agent_command(p_id uuid, p_status text, p_result jsonb)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := auth.uid();
  n int;
begin
  if uid is null or not private.is_owner_session() then
    raise exception 'Only the Virlin app on your phone can report results.';
  end if;
  if p_status not in ('done', 'rejected', 'failed', 'needs_choice') then
    raise exception 'Unknown result status.';
  end if;
  if p_result is not null and pg_column_size(p_result) >= 8192 then
    raise exception 'Result too large.';
  end if;
  update public.agent_commands set status = p_status, result = p_result, finished_at = now()
    where id = p_id and user_id = uid and status = 'claimed';
  get diagnostics n = row_count;
  return n = 1;
end;
$$;

-- Owner or assistant: cancel a command that has not run yet. Returns the row's status afterwards.
create or replace function public.cancel_agent_command(p_id uuid)
returns text language plpgsql security definer set search_path = '' as $$
declare
  uid uuid := auth.uid();
  s text;
begin
  if uid is null then raise exception 'Not signed in.'; end if;
  update public.agent_commands set status = 'cancelled', finished_at = now(),
         result = jsonb_build_object('message', 'Cancelled before it ran.')
    where id = p_id and user_id = uid and status = 'pending' and expires_at > now();
  select status into s from public.agent_commands where id = p_id and user_id = uid;
  return s;
end;
$$;

revoke all on function public.claim_agent_commands(text) from public, anon;
revoke all on function public.finish_agent_command(uuid, text, jsonb) from public, anon;
revoke all on function public.cancel_agent_command(uuid) from public, anon;
grant execute on function public.claim_agent_commands(text) to authenticated;
grant execute on function public.finish_agent_command(uuid, text, jsonb) to authenticated;
grant execute on function public.cancel_agent_command(uuid) to authenticated;
revoke all on function private.stamp_agent_command() from public, anon, authenticated;
