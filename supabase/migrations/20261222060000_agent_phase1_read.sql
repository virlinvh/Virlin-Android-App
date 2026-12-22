-- Applied to Supabase project cfpxsuwkohrtzyohqkby (virlin-agent) on 2026-12-22 as "agent_phase1_read".
-- Kept here as the record of the schema; the live database is the source of truth.
-- Virlin agent control, phase 1 (read only).
-- The phone is the only writer of Virlin data; assistants (OAuth clients) can only read the
-- summary the phone uploads, and append a line to the audit log.

create schema if not exists private;
revoke all on schema private from public, anon, authenticated;

-- One owner: the first account to sign up owns this project. Any later sign-up is refused.
create or replace function private.enforce_single_owner()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
  if exists (select 1 from auth.users where id <> new.id) then
    raise exception 'This Virlin backend already has an owner.';
  end if;
  return new;
end;
$$;
drop trigger if exists virlin_single_owner on auth.users;
create trigger virlin_single_owner before insert on auth.users
  for each row execute function private.enforce_single_owner();

-- True for the person's own session (phone or consent page), false for an assistant's token.
create or replace function private.is_owner_session()
returns boolean language sql stable set search_path = '' as $$
  select (auth.jwt() ->> 'client_id') is null
$$;
grant usage on schema private to authenticated;
grant execute on function private.is_owner_session() to authenticated;

create table public.devices (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  device_key text not null check (char_length(device_key) between 8 and 64),
  name text check (char_length(name) <= 120),
  app_version text check (char_length(app_version) <= 64),
  push_token text check (char_length(push_token) <= 4096),
  last_seen_at timestamptz not null default now(),
  created_at timestamptz not null default now(),
  unique (user_id, device_key)
);
alter table public.devices enable row level security;
create policy "Owner reads own devices" on public.devices for select to authenticated
  using (user_id = (select auth.uid()));
create policy "Phone registers itself" on public.devices for insert to authenticated
  with check (user_id = (select auth.uid()) and (select private.is_owner_session()));
create policy "Phone updates itself" on public.devices for update to authenticated
  using (user_id = (select auth.uid()) and (select private.is_owner_session()))
  with check (user_id = (select auth.uid()) and (select private.is_owner_session()));
create policy "Phone removes itself" on public.devices for delete to authenticated
  using (user_id = (select auth.uid()) and (select private.is_owner_session()));

create table public.state_snapshot (
  user_id uuid primary key default auth.uid() references auth.users (id) on delete cascade,
  device_key text not null check (char_length(device_key) between 8 and 64),
  schema_version int not null default 1,
  version bigint not null default 1,
  as_of timestamptz not null,
  payload jsonb not null check (pg_column_size(payload) < 2000000),
  updated_at timestamptz not null default now()
);
alter table public.state_snapshot enable row level security;
create policy "Owner and assistants read the summary" on public.state_snapshot for select to authenticated
  using (user_id = (select auth.uid()));
create policy "Phone writes the summary" on public.state_snapshot for insert to authenticated
  with check (user_id = (select auth.uid()) and (select private.is_owner_session()));
create policy "Phone replaces the summary" on public.state_snapshot for update to authenticated
  using (user_id = (select auth.uid()) and (select private.is_owner_session()))
  with check (user_id = (select auth.uid()) and (select private.is_owner_session()));
create policy "Phone clears the summary" on public.state_snapshot for delete to authenticated
  using (user_id = (select auth.uid()) and (select private.is_owner_session()));

create or replace function private.touch_snapshot()
returns trigger language plpgsql set search_path = '' as $$
begin
  new.updated_at := now();
  if tg_op = 'UPDATE' then new.version := old.version + 1; end if;
  return new;
end;
$$;
create trigger state_snapshot_touch before insert or update on public.state_snapshot
  for each row execute function private.touch_snapshot();

create table public.audit_log (
  id bigint generated always as identity primary key,
  user_id uuid not null default auth.uid() references auth.users (id) on delete cascade,
  actor text not null,
  action text not null check (char_length(action) <= 64),
  detail jsonb check (pg_column_size(detail) < 4000),
  created_at timestamptz not null default now()
);
create index audit_log_user_time on public.audit_log (user_id, created_at desc);
alter table public.audit_log enable row level security;

create or replace function private.stamp_audit()
returns trigger language plpgsql set search_path = '' as $$
begin
  new.user_id := auth.uid();
  new.actor := coalesce(auth.jwt() ->> 'client_id', 'owner');
  new.created_at := now();
  return new;
end;
$$;
create trigger audit_log_stamp before insert on public.audit_log
  for each row execute function private.stamp_audit();
create policy "Owner reads the log" on public.audit_log for select to authenticated
  using (user_id = (select auth.uid()));
create policy "Anyone signed in as the owner appends" on public.audit_log for insert to authenticated
  with check (user_id = (select auth.uid()));
-- No update or delete policy: nobody can change or remove log lines through the API.

revoke all on public.devices, public.state_snapshot, public.audit_log from anon;
