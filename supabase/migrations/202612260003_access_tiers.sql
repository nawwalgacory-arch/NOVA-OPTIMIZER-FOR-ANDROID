-- Add edition-aware USER and SUPPORT license durations.
alter table public.licenses
  add column if not exists access_tier text not null default 'USER'
    check (access_tier in ('USER', 'SUPPORT')),
  add column if not exists duration_months integer
    check (duration_months is null or duration_months between 1 and 120);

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

  if not found then return jsonb_build_object('ok', false, 'reason', 'invalid_key'); end if;
  if lic.revoked_at is not null then return jsonb_build_object('ok', false, 'reason', 'revoked'); end if;

  if lic.activated_at is null then
    update public.licenses
       set activated_at = now_at,
           expires_at = now_at + case
             when duration_months is not null then make_interval(months => duration_months)
             else make_interval(days => duration_days)
           end
     where id = lic.id
     returning * into lic;
  end if;

  if lic.expires_at <= now_at then return jsonb_build_object('ok', false, 'reason', 'expired'); end if;

  if not exists (select 1 from public.license_devices where license_id = lic.id and install_id = p_install_id) then
    select count(*) into device_count from public.license_devices where license_id = lic.id;
    if device_count >= lic.device_limit then return jsonb_build_object('ok', false, 'reason', 'device_limit'); end if;
    insert into public.license_devices(license_id, install_id) values (lic.id, p_install_id);
  else
    update public.license_devices set last_seen_at = now_at
     where license_id = lic.id and install_id = p_install_id;
  end if;

  return jsonb_build_object('ok', true, 'tier', lic.access_tier,
    'activated_at', lic.activated_at, 'expires_at', lic.expires_at,
    'device_limit', lic.device_limit);
end;
$$;
revoke all on function public.activate_nova_license(text, text) from public, anon, authenticated;
grant execute on function public.activate_nova_license(text, text) to service_role;

create or replace function public.check_nova_license(p_key_hash text, p_install_id text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
  lic public.licenses%rowtype;
  now_at timestamptz := now();
begin
  if p_key_hash is null or length(p_key_hash) <> 64
     or p_install_id is null or length(p_install_id) < 16
     or length(p_install_id) > 128 then
    return jsonb_build_object('ok', false, 'reason', 'invalid_request');
  end if;

  select l.* into lic
    from public.licenses l
    join public.license_devices d on d.license_id = l.id
   where l.key_hash = p_key_hash and d.install_id = p_install_id
   for update of l;

  if not found then return jsonb_build_object('ok', false, 'reason', 'not_activated_on_device'); end if;
  if lic.revoked_at is not null then return jsonb_build_object('ok', false, 'reason', 'revoked'); end if;
  if lic.expires_at is null or lic.expires_at <= now_at then
    return jsonb_build_object('ok', false, 'reason', 'expired');
  end if;

  update public.license_devices set last_seen_at = now_at
   where license_id = lic.id and install_id = p_install_id;

  return jsonb_build_object('ok', true, 'tier', lic.access_tier,
    'activated_at', lic.activated_at, 'expires_at', lic.expires_at,
    'server_time', now_at);
end;
$$;
revoke all on function public.check_nova_license(text, text) from public, anon, authenticated;
grant execute on function public.check_nova_license(text, text) to service_role;
