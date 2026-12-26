# NOVA FPS BOOSTER

Android-first gaming utility with a landscape black/cyan dashboard.

## Editions and access tiers

### USER / BASIC APK
- Standard booster dashboard.
- Game/app selection and launch.
- No Advanced Optimizer, Graphics Unlock Center, Developer System, or Key Center.
- USER flavor has no Developer or Support access keys configured.

### DEV APK
- Includes the Developer access gate.
- `DEVELOPER_NOVA_BOOSTER` opens the Developer License Key Center prototype.
- `SUPPORT_NOVA_BOOSTER` opens only the Support Booster area: Advanced Optimizer and Graphics Unlock Center.
- Support access must not inherit Developer authorization and cannot open Key Center.
- Developer key session is reset whenever the special-access gate is opened.

## Support Booster prototype
- Advanced Optimizer profiles: SMART, PERFORMANCE, EXTREME.
- Graphics presets: STANDARD, VIVID, HD, ULTRA.
- Profile selections are stored locally on the device.
- The three-month Support expiry currently uses local app storage and is not account-bound or tamper-resistant. A server-side license service is required for production.

## Current app behavior
- Game library detects apps marked by Android as games. If Android reports no games, it displays launchable apps as a fallback.
- Selected app launch action.
- Dashboard reads available/total system RAM and battery temperature from Android when available (snapshot on dashboard open; refresh button reloads them).
- FPS and CPU/GPU live measurements are not fabricated; they remain unavailable unless supported by a device-specific API.

## DNS Tuner and Smart Booster
- DNS Tuner works without creating a VPN connection. It copies a selected Private DNS hostname (Cloudflare, Google, or Quad9) and opens Android network settings; the user must manually choose Private DNS provider hostname and save it. Exact settings labels and paths vary by device manufacturer.
- The DNS response test performs a hostname lookup using the device's currently active resolver. It is not a Wi-Fi throughput test and does not guarantee lower latency or faster downloads.
- Smart Booster checks Android-reported memory, power-saver, battery-temperature, and thermal information where available, then launches the selected game. It does not change CPU/GPU clocks or guarantee higher FPS.
- DNS Tuner and Smart Booster are part of the shared dashboard in USER and DEV editions. The Support access tier also receives them with the standard dashboard.

## Important Android limitations
A normal third-party Android app cannot universally force GPU clocks, unlock a game's FPS cap, change another app's rendering pipeline, or safely terminate arbitrary background processes. Actual performance changes depend on device-maker APIs, Android version, game support, and user-granted privileges. The current Optimize action launches the selected app; it does not claim to increase FPS.

## Licensing and security
The Developer and Support keys are compiled into the DEV APK and can be extracted. The local Key Center generator is a demonstration only; generated keys are not active licenses. Production key generation, first-activation timing, account/device limits, expiry, revocation, and validation must be implemented by a secure backend with secrets kept server-side.

## Build
Use JDK 17 and Android SDK 35.
- USER: `gradle --no-daemon assembleUserDebug`
- DEV: `gradle --no-daemon assembleDevDebug`
- Both: `gradle --no-daemon assembleUserDebug assembleDevDebug`

GitHub Actions builds both debug APK variants on pushes to `main`.
