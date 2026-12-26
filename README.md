# NOVA FPS BOOSTER

Android-first gaming utility with a landscape black/cyan dashboard.

## Editions and access tiers

### USER / BASIC APK
- Standard booster dashboard, game/app selection, and launch.
- No Advanced Optimizer, Graphics Unlock Center, Developer System, or Key Center.
- USER flavor has no Developer or Support access keys configured.

### DEV APK
- Developer access is checked by the server; its secret is not embedded in the APK. The Key Center uses Supabase Auth admin login and server-side license create/list/revoke operations.
- Support access is activated with a server-issued SUPPORT license key from the separate Support License Login.
- Support cannot inherit Developer authorization or open Key Center.
- Developer authorization resets whenever the special-access gate is opened.

## Support Booster prototype
- Advanced Optimizer profiles: SMART, PERFORMANCE, EXTREME.
- Graphics presets: STANDARD, VIVID, HD, ULTRA, SUPER EKD (highest visual preset). SUPER EKD is a visual profile target; it does not provide universal 4K upscaling or DLSS processing.
- Support access requires a server-validated SUPPORT license. Advanced Optimizer and Graphics Unlock Center revalidate before opening.
- Floating Panel reports BELUM BOOST, BOOSTING…, SUDAH BOOST, or BOOST GAGAL. SUDAH BOOST means NOVA completed its supported system checks before launching the selected game; it does not mean CPU/GPU overclocking or guaranteed FPS gains. The status resets when the selected game changes or the service restarts.

## Current app behavior
- Game library detects Android apps marked as games; if none are reported, it falls back to launchable apps.
- Dashboard reads system RAM and battery temperature when available.
- FPS and CPU/GPU live measurements are not fabricated; they remain unavailable unless supported by a device-specific API.

## DNS Tuner and Smart Booster
- DNS Tuner works without a VPN. It copies a Private DNS hostname (Cloudflare, Google, or Quad9) and opens Android network settings; the user must manually select the provider hostname and save it.
- DNS testing sends a DNS query to each provider over DNS-over-HTTPS (DoH) and compares the measured HTTPS response time (two samples per provider). This includes network/TLS overhead and is not a raw UDP DNS benchmark, Wi-Fi throughput test, or guarantee of faster internet.
- Smart Booster checks Android-reported memory, power-saver, battery-temperature, and thermal information where available, then launches the selected game. It does not change CPU/GPU clocks or guarantee higher FPS.
- DNS Tuner and Smart Booster are shared by USER and DEV editions.

## Android limitations
A normal third-party Android app cannot universally force GPU clocks, unlock a game's FPS cap, change another app's rendering pipeline, or safely terminate arbitrary background processes. Performance depends on device-maker APIs, Android version, game support, and user-granted privileges.

## License system
The Supabase backend in `supabase/` supports first activation, server-time expiry, device limits, revocation, and distinct USER/SUPPORT tiers. The Android app now has USER activation and SUPPORT license login screens. License keys are encrypted locally with Android Keystore; the app revalidates on launch/resume, every 60 seconds while open, and before Support-only screens. An expired/revoked USER session returns to license activation; an expired/revoked SUPPORT session is cleared and its restricted features are locked. See [supabase/README.md](supabase/README.md).

**Still required before live activation:** the account owner must create/configure the Supabase project, run all four SQL migrations, deploy all six Edge Functions, and set the GitHub Actions repository secrets `NOVA_SUPABASE_URL` and `NOVA_SUPABASE_ANON_KEY`. The service-role key and Developer access key must remain in Supabase server secrets; never put them in the APK or source code. The DEV Key Center now signs in with a Supabase Auth administrator account and calls server-side create/list/revoke endpoints. A trusted admin UUID must first be enabled in `public.nova_admins`; see [supabase/README.md](supabase/README.md). Current APKs are debug builds and are not production-signed.

## Build
Use JDK 17 and Android SDK 35.
- USER: `gradle --no-daemon assembleUserDebug`
- DEV: `gradle --no-daemon assembleDevDebug`
- Both: `gradle --no-daemon assembleUserDebug assembleDevDebug`

GitHub Actions builds both debug APK variants on pushes to `main`. Add the two public Supabase client values as repository Actions secrets so new APKs can contact the license server. Local builds can use `NOVA_SUPABASE_URL` and `NOVA_SUPABASE_ANON_KEY` in the user's Gradle properties.
