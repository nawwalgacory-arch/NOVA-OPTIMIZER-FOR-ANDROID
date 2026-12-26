# NOVA FPS BOOSTER — License Server (Supabase)

This is the first server-side foundation for real license activation. It is deliberately separate from the Android app so private secrets never need to be placed in an APK.

## What it provides

- License values are stored as SHA-256 hashes, not readable keys.
- The validity period starts on the first successful activation.
- A license can be limited to a chosen number of app installations.
- Revoke is checked by the server.
- USER apps call only the public activation endpoint. Admin functions require a private secret.

## Setup (owner action required)

1. Create a Supabase project at https://supabase.com.
2. Open **SQL Editor**, paste and run `migrations/202612260001_license_system.sql`.
3. Deploy these Edge Functions: `activate-license`, `admin-create-license`, and `admin-revoke-license`.
4. Set Edge Function secrets in Supabase:
   - `SUPABASE_URL`
   - `SUPABASE_SERVICE_ROLE_KEY` (server-side only; NEVER put this in Android, GitHub, or a public website)
   - `NOVA_ADMIN_SECRET` (a long random secret used only by the owner/admin tool)
5. Keep the Supabase project URL and publishable/anon key for Android configuration. Never expose the service-role key.
6. After the project exists, configure the Android client to call `activate-license`; do not ship the old local demo generator as a production license system.

## Endpoint contracts

### Activate (public)

POST `/functions/v1/activate-license`

```json
{ "licenseKey": "NOVA-XXXXX-XXXXX-XXXXX-XXXXX", "installId": "random-app-install-id" }
```

Successful response contains `ok: true`, `activated_at`, and `expires_at`. Failures return reasons such as `invalid_key`, `expired`, `revoked`, or `device_limit`.

### Create (admin only)

POST `/functions/v1/admin-create-license`

Header: `x-nova-admin-secret: <NOVA_ADMIN_SECRET>`

```json
{ "durationDays": 30, "deviceLimit": 1 }
```

The generated plaintext key is returned once. Store it safely; only its hash is retained by the database.

### Revoke (admin only)

POST `/functions/v1/admin-revoke-license`

Header: `x-nova-admin-secret: <NOVA_ADMIN_SECRET>`

```json
{ "licenseKey": "NOVA-XXXXX-XXXXX-XXXXX-XXXXX" }
```

## Important production notes

- The Android app must use a random installation ID, not a hardware serial or IMEI. A reinstall may create a new installation ID; stronger device binding can be added later with Play Integrity.
- The local Developer/Support keys in the current APK are still extractable. This server foundation does not yet migrate those gates; do not treat the current debug APK as production-secure.
- Add rate limiting, abuse monitoring, authenticated admin access, and an owner-only admin interface before public commercial release.
- Supabase project creation and secret configuration require the account owner's action. No account credentials or private keys should be shared in chat.
