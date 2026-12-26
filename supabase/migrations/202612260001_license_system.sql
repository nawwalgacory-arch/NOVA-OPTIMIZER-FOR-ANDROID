-- NOVA FPS BOOSTER license backend
-- Run in the Supabase SQL Editor. All privileged operations are server-side.

create extension if not exists pgcrypto;

create table if not exists public.licenses (
  id uuid primary key default gen_random_uuid(),
  key_hash text not null unique,
  duration_days integer not null check (duration_days > 0),
  device_limit integer not null default 1 check (device_limit > 0),
  created_at timestamptz not null default now(),
  activated_at timestamptz,
  expires_at timestamptz,
  revoked_at timestamptz
);

create table if not exists public.license_devices (
  id uuid primary key default gen_random_uuid(),
  license_id uuid not null references public.licenses(id) on delete cascade,
  install_id text not null,
  activated_at timestamptz not null default now(),
  last_seen_at timestamptz not null default now(),
  unique (license_id, install_id)
);

alter table public.licenses enable row level security;
alter table public.license_devices enable row level security;

-- No client-side table access. Edge Functions use the service-role key.
revoke all on public.licenses from anon, authenticated;
revoke all on public.license_devices from anon, authenticated;

create or replace function public.activate_nova_license(p_key_hash text, p_install_id text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  lic public.licenses%rowtype;
  device_count integer;
  now_at timestamptz := now();
begin
  if p_key_hash is null or length(p_key_hash) <> 64
     or p_install_id is null or length(p_install_id) < 16
     or length(p_install_id) > 128 then
    return jsonb_build_object('ok', false, 'reason', 'invalid_request');
  end if;

  select * into lic from public.licenses
    where key_hash = p_key_hash
    for update;

  if not found then
    return jsonb_build_object('ok', false, 'reason', 'invalid_key');
  end if;
  if lic.revoked_at is not null then
    return jsonb_build_object('ok', false, 'reason', 'revoked');
  end if;

  if lic.activated_at is null then
    update public.licenses
      set activated_at = now_at,
          expires_at = now_at + make_interval(days => duration_days)
      where id = lic.id
      returning * into lic;
  end if;

  if lic.expires_at <= now_at then
    return jsonb_build_object('ok', false, 'reason', 'expired');
  end if;

  if not exists (
    select 1 from public.license_devices
      where license_id = lic.id and install_id = p_install_id
  ) then
    select count(*) into device_count
      from public.license_devices where license_id = lic.id;
    if device_count >= lic.device_limit then
      return jsonb_build_object('ok', false, 'reason', 'device_limit');
    end if;
    insert into public.license_devices(license_id, install_id)
      values (lic.id, p_install_id);
  else
    update public.license_devices
      set last_seen_at = now_at
      where license_id = lic.id and install_id = p_install_id;
  end if;

  return jsonb_build_object(
    'ok', true,
    'activated_at', lic.activated_at,
    'expires_at', lic.expires_at,
    'device_limit', lic.device_limit
  );
end;
$$;

revoke all on function public.activate_nova_license(text, text) from public, anon, authenticated;
grant execute on function public.activate_nova_license(text, text) to service_role;
