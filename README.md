# Camera Probe v0.1.0

Offline native Android Camera2 diagnostic for Vivo T3 Ultra and other Android 9+ devices. No network permission, AI models, analytics, storage permission or root. Test photos are kept in memory or private temporary cache; only an explicitly exported report contains capability and capture metadata.

## Build

JDK 17, Android SDK platform 35, build tools 35.0.0, Gradle 8.9. Run gradle :app:assembleDebug :app:lintDebug or use the GitHub Actions workflow. APK: app/build/outputs/apk/debug/app-debug.apk. Gradle is provisioned by CI; no wrapper included. Debug builds from different machines may have different signing keys.

## Run on Vivo

1. Install the built APK and grant Camera permission.
2. Select each exposed camera ID, wait for READY JPEG, point at an ordinary non-private scene, then tap Test JPEG and Test manual.
3. If RAW is advertised, enable RAW session and tap Test RAW / DNG after preview is ready. A rejected preview+RAW session is not proof that RAW is universally unsupported.
4. Export JSON via the system file picker. Review before sharing. It includes model/build metadata, but no photo pixels, serial number, account details or location.

## Scope

Advertised hardware level, request/result keys, lens/AF/OIS/AWB ranges, exposure/ISO, standard and high-resolution stream sizes, physical IDs and Camera2 extensions. Actual preview+JPEG and preview+RAW configuration, JPEG bounds checks, manual sensor metadata with 5% tolerance, timestamp matching and DNG container header checks. Full resolution, full decode, image quality, independent manual focus/WB/OIS, physical-only lenses, bursts and OEM extension capture remain untested. Preview is diagnostic rather than calibrated. The app does not bypass OEM restrictions.

## Architecture

Capabilities reads metadata; CameraProbe owns a background capture session; ProbePolicy is pure numeric logic; MainActivity provides native UI and JSON export. See VALIDATION.md for verification scope.
