-- Developer Key Center authorization.
-- Add an auth.users UUID to this table only for trusted administrators.
create table if not exists public.nova_admins (
  user_id uuid primary key references auth.users(id) on delete cascade,
  active boolean not null default true,
  created_at timestamptz not null default now()
);
alter table public.nova_admins enable row level security;
revoke all on public.nova_admins from anon, authenticated;
grant all on public.nova_admins to service_role;
