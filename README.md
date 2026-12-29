# NOVA FPS BOOSTER

NOVA FPS BOOSTER is an Android gaming utility with a landscape dashboard and a compact floating game panel. The project targets Android 12 and newer.

## Current direction

- One universal app build; no USER/DEV APK split and no license-key login.
- NOVA branding with a dark interface and cyan accents.
- Graphics Unlock / Graphics preset feature is removed from the product scope.
- The Floating Panel includes a game HUD, Boost toggle, battery and clock information, and NOVA controls.
- Monitoring Info provides independent FPS/CPU/RAM visibility, text size, and color settings, plus a configurable refresh interval.
- Floating Panel position, opacity, size, and lock state are saved locally.
- FPS overlay, crosshair, display resolution/DPI controls, and Shizuku-dependent operations require the relevant Android permissions and device support.

## Monitoring behavior and limitations

- RAM and battery values are read from Android system services.
- CPU usage is calculated from Linux `/proc/stat` counters. A first sample is needed before a percentage can be calculated; unsupported or unreadable counters are reported as unavailable.
- FPS is read from SurfaceFlinger layer latency through Shizuku. Layer names and latency access differ between device manufacturers and games. If the target layer cannot be read or Shizuku permission is missing, NOVA reports the limitation instead of inventing an FPS value.
- A normal third-party Android app cannot universally force GPU clocks, unlock a game's FPS cap, alter another app's rendering pipeline, or guarantee higher FPS.

## Boost behavior

The Boost control runs supported Android checks and can launch the selected game. A successful status means those checks and the launch request completed; it does not mean CPU/GPU overclocking or guaranteed performance gains. Android thermal and memory conditions can still limit performance.

## Shizuku and system controls

Shizuku-dependent actions are available only when Shizuku is running and NOVA has been granted permission. Resolution and density changes affect the Android display configuration. Use the reset action if the custom display profile causes layout problems. Do not apply settings you do not understand.

## Public overlay hosting

The overlay is packaged in the APK and mirrored at `docs/overlay/index.html`. To publish a public HTTPS URL without using a GitHub Pages address:

1. Create a site in Netlify and connect this repository, or create an empty Netlify site.
2. In the repository's GitHub Actions secrets, add `NETLIFY_AUTH_TOKEN` and `NETLIFY_SITE_ID`.
3. Run **Deploy NOVA Talking Overlay** from the repository's Actions tab.
4. Copy the production HTTPS URL shown in the deployment log and use it as the streaming Browser Source.

The deployment workflow is manual and does not publish anything until both secrets are configured. No public URL is claimed before Netlify confirms a successful deployment. The published directory is `app/src/main/assets/overlay`.

## Build

Requirements:
- JDK 17
- Android SDK 35
- Gradle wrapper included in the repository

Build the single debug APK:

```bash
./gradlew --no-daemon assembleDebug
```

Expected output:

```
app/build/outputs/apk/debug/app-debug.apk
```

Debug APKs are for testing and are not production-signed. A successful source commit does not mean an APK has been built or tested on a physical device.
