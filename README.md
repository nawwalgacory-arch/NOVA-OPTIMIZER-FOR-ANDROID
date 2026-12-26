# NOVA FPS BOOSTER

Android-first gaming utility with a landscape black/cyan dashboard.

## Editions and access tiers

### USER / BASIC APK
- Standard booster dashboard, game/app selection, and launch.
- No Advanced Optimizer, Graphics Unlock Center, Developer System, or Key Center.
- USER flavor has no Developer or Support access keys configured.

### DEV APK
- `DEVELOPER_NOVA_BOOSTER` opens the Developer License Key Center prototype.
- `SUPPORT_NOVA_BOOSTER` opens only Advanced Optimizer and Graphics Unlock Center.
- Support cannot inherit Developer authorization or open Key Center.
- Developer authorization resets whenever the special-access gate is opened.

## Support Booster prototype
- Advanced Optimizer profiles: SMART, PERFORMANCE, EXTREME.
- Graphics presets: STANDARD, VIVID, HD, ULTRA.
- Selections and three-month expiry currently use local storage; expiry is not account-bound or tamper-resistant.

## Current app behavior
- Game library detects Android apps marked as games; if none are reported, it falls back to launchable apps.
- Dashboard reads system RAM and battery temperature when available.
- FPS and CPU/GPU live measurements are not fabricated; they remain unavailable unless supported by a device-specific API.

## DNS Tuner and Smart Booster
- DNS Tuner works without a VPN. It copies a Private DNS hostname (Cloudflare, Google, or Quad9) and opens Android network settings; the user must manually select the provider hostname and save it.
- DNS testing performs a hostname lookup using the current system resolver. It is not a Wi-Fi throughput test and does not guarantee faster internet.
- Smart Booster checks Android-reported memory, power-saver, battery-temperature, and thermal information where available, then launches the selected game. It does not change CPU/GPU clocks or guarantee higher FPS.
- DNS Tuner and Smart Booster are shared by USER and DEV editions.

## Android limitations
A normal third-party Android app cannot universally force GPU clocks, unlock a game's FPS cap, change another app's rendering pipeline, or safely terminate arbitrary background processes. Performance depends on device-maker APIs, Android version, game support, and user-granted privileges.

## License system
The local Developer/Support keys and Key Center are prototypes only, not secure for production. A Supabase backend foundation is now in `supabase/`: database migration and Edge Functions for first activation, expiry, device limits, key creation, listing, and revocation. See [supabase/README.md](supabase/README.md).

**Not connected yet:** the account owner must create the Supabase project. After that, its URL and publishable key can be configured in Android. The service-role key and admin secret must remain server-side. The Android USER activation screen and DEV admin interface still need to be connected. Current debug APKs are not production-secure.

## Build
Use JDK 17 and Android SDK 35.
- USER: `gradle --no-daemon assembleUserDebug`
- DEV: `gradle --no-daemon assembleDevDebug`
- Both: `gradle --no-daemon assembleUserDebug assembleDevDebug`

GitHub Actions builds both debug APK variants on pushes to `main`.
