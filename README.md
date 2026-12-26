# NOVA FPS BOOSTER

Android-first gaming utility with a landscape black/cyan dashboard.

## Editions
- USER: `gradle assembleUserDebug`
- DEV: `gradle assembleDevDebug`

Application IDs:
- USER: `com.nova.fpsbooster`
- DEV: `com.nova.fpsbooster.dev`

## Current prototype
- Landscape dashboard and app/game selection.
- Selected app launch action.
- Separate USER and DEV build flavors.
- Developer access prototype and license-duration UI placeholders.

## Important Android limitations
A normal third-party Android app cannot universally force GPU clocks, unlock a game's FPS cap, change another app's rendering pipeline, or safely terminate arbitrary background processes. Actual performance changes depend on device-maker APIs, Android version, game support, and user-granted privileges. The current optimize action performs safe app-side preparation and launches the selected app; it does not claim to increase FPS.

## Licensing
The developer key shown in this prototype is a local demonstration gate and is extractable from an APK. Do not use it to protect production access. Production key generation, purchase-duration activation (1 day, 7 days, 1 month, 1 year), device limits, revocation, and validation must be implemented with a secure backend and server-side secrets.

## Build
Use JDK 17 and Android SDK 35. GitHub Actions builds both debug APK variants on pushes to `main`.
