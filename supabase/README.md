# NOVA FPS BOOSTER — License Server (Supabase)

This is the server-side foundation for license activation. Private secrets stay on the server and must never be placed in the Android APK.

## What it provides
- License values are stored as SHA-256 hashes, not readable keys.
- Validity starts on first successful activation.
- Device limits, expiry, and revocation are checked server-side.
- Admin endpoints create, list, and revoke licenses.

## Setup (account owner action required)
1. Create a Supabase project at https://supabase.com.
2. Run `migrations/202612260001_license_system.sql` in the Supabase SQL Editor.
3. Run the additional migrations `migrations/202612260002_license_revalidation.sql`, `migrations/202612260003_access_tiers.sql`, and `migrations/202612260004_admin_accounts.sql`.
4. Deploy all six Edge Functions: `activate-license`, `check-license`, `verify-developer`, `admin-create-license`, `admin-list-licenses`, and `admin-revoke-license`.
5. Set Edge Function secrets: `SUPABASE_URL`, `SUPABASE_ANON_KEY`, `SUPABASE_SERVICE_ROLE_KEY`, and `NOVA_DEVELOPER_ACCESS_KEY` (set the Developer access key here; do not put it in the APK). Admin create/list/revoke endpoints now require a valid Supabase Auth user whose UUID is enabled in `public.nova_admins`; they do not accept a shared admin secret.
6. Keep the service-role key and all private secrets only in Supabase Edge Function secrets. Never put them in Android, GitHub source code, or a public website.
7. Keep normal JWT verification enabled for all six Edge Functions. The three admin functions additionally validate the signed-in Supabase Auth user against the active `public.nova_admins` table.
8. Add GitHub Actions repository secrets `NOVA_SUPABASE_URL` and `NOVA_SUPABASE_ANON_KEY` to inject the public client configuration into APK builds. For local builds, set the same names in your local `~/.gradle/gradle.properties`. The anon/publishable key is designed for clients; never add the service-role key or admin secret.

## Endpoint contracts

### Activate (public)
POST `/functions/v1/activate-license`
```json
{ "licenseKey": "NOVA-XXXXX-XXXXX-XXXXX-XXXXX", "installId": "random-app-install-id" }
```
Success returns `ok: true`, `activated_at`, and `expires_at`. Failure reasons include `invalid_key`, `expired`, `revoked`, and `device_limit`.

### Verify Developer access (public)
POST `/functions/v1/verify-developer`
```json
{ "accessKey": "your-private-developer-access-key" }
```
The expected value is stored only in the `NOVA_DEVELOPER_ACCESS_KEY` server secret.

### Revalidate (public)
POST `/functions/v1/check-license`
```json
{ "licenseKey": "NOVA-XXXXX-XXXXX-XXXXX-XXXXX", "installId": "same-random-app-install-id" }
```
The server checks device activation, revocation, and expiry using server time. Android should revalidate on launch/resume and before every restricted action; on expired/revoked response it must clear local access and return to activation.

### Create (admin only)
POST `/functions/v1/admin-create-license`
Header: `Authorization: Bearer <Supabase Auth access token>` and `apikey: <anon key>`.
```json
{ "tier": "USER", "durationDays": 30, "deviceLimit": 1 }
```
For SUPPORT, send `{"tier":"SUPPORT","durationMonths":3,"deviceLimit":1}` to issue exactly three calendar months. USER uses `durationDays`. The plaintext key is returned once; only its hash is stored.

### List (admin only)
GET `/functions/v1/admin-list-licenses`
Header: `Authorization: Bearer <Supabase Auth access token>` and `apikey: <anon key>`.
Returns up to 200 recent licenses with status, dates, device limit, and device count. Full keys are not exposed.

### Revoke (admin only)
POST `/functions/v1/admin-revoke-license`
Header: `Authorization: Bearer <Supabase Auth access token>` and `apikey: <anon key>`.
```json
{ "licenseKey": "NOVA-XXXXX-XXXXX-XXXXX-XXXXX" }
```

## Production notes
- Android should use a random installation ID, not a hardware serial or IMEI. Reinstalling may create a new ID; stronger binding can later use Play Integrity.
- Developer access is checked by the `verify-developer` Edge Function. Support access uses server-issued SUPPORT licenses. Admin create/list/revoke require Supabase Auth plus an active `nova_admins` record. Current builds are debug-signed; configure production signing before public release.
- Add rate limiting, abuse monitoring, authenticated admin access, and an owner-only admin interface before public release.
- Project creation and secret configuration require the account owner. Never share passwords, service-role keys, or admin secrets in chat.


### Configure a Key Center administrator

1. Create the trusted administrator account in Supabase Authentication (email/password).
2. Copy that account's user UUID from Authentication > Users.
3. Run this SQL in the Supabase SQL Editor, replacing the UUID:
   ```sql
   insert into public.nova_admins (user_id, active)
   values ('00000000-0000-0000-0000-000000000000', true);
   ```
4. In the DEV APK, open Developer access using the server-configured Developer access key, then sign in to Key Center with this Supabase admin email/password.
5. The server checks both the Auth identity and the active `nova_admins` row before allowing create/list/revoke. Removing the row or setting `active=false` disables admin access.

The app keeps the admin access token only in memory for the current app process; signing in again is required after the app is restarted. Never place the Supabase service-role key, Developer access key, or admin password in the APK or repository.
