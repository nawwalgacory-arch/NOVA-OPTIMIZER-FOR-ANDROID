-- Server-authoritative NOVA license revalidation.
-- Run after 202612260001_license_system.sql.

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
   where l.key_hash = p_key_hash
     and d.install_id = p_install_id
   for update of l;

  if not found then
    return jsonb_build_object('ok', false, 'reason', 'not_activated_on_device');
  end if;
  if lic.revoked_at is not null then
    return jsonb_build_object('ok', false, 'reason', 'revoked');
  end if;
  if lic.expires_at is null or lic.expires_at <= now_at then
    return jsonb_build_object('ok', false, 'reason', 'expired');
  end if;

  update public.license_devices
     set last_seen_at = now_at
   where license_id = lic.id and install_id = p_install_id;

  return jsonb_build_object(
    'ok', true,
    'activated_at', lic.activated_at,
    'expires_at', lic.expires_at,
    'server_time', now_at
  );
end;
$$;

revoke all on function public.check_nova_license(text, text) from public, anon, authenticated;
grant execute on function public.check_nova_license(text, text) to service_role;
