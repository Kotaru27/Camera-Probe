# Pro Camera v0.4.0 — Cinematic Imaging Engine

Same app ID; existing camera and diagnostic modes retained. Offline, no learned model or network permission.

New: Adaptive exposure allows up to ~1/15s in dim low-motion conditions and falls back to HAL AE when the requested target exceeds the constrained sensor budget. Requests high-quality HAL noise reduction when supported; the effect is uncalibrated. Exposure calculations are heuristics, not a replacement for real motion estimation.

In the scrollable control panel select Photo look: Off, Auto, Natural, Cinematic, Film, Moody, Landscape, Monochrome. Strength 0–100%. Auto uses image luminance/shadow/highlight and green/blue fractions, not semantic recognition. The look is applied after capture in sRGB using a generated original 17^3 LUT v2 with tetrahedral interpolation, linear-light luminance curves and gamut compression. Not a live graded preview. Original HAL JPEG is always saved first; the grade is a separate JPEG in the same folder. Orientation and selected exposure EXIF tags are copied; GPS/private maker notes are not copied. Off/zero strength saves only the original. Grade failure preserves the original. Android 9 retains app-specific storage fallback.

Export capture log from the scrollable controls: up to 200 private records, requested/actual exposure and NR mode, selected look, timings and save result; no pixels or location. No RAW recovery, standalone software denoise, GPU preview, automatic framing, HDR fusion or external LUT imports yet. Physical latency, appearance, orientation and colour profile still need device verification. Debug signatures can differ between builds.

# Pro Camera — foundation v0.3.0

Native offline Camera2 still photography prototype for the tested Vivo V2426. Same application ID as Camera Probe. Open Diagnostics to access the existing v0.2 hardware suite. No network permission, AI models, location or general storage permission.

## Use

Grant camera permission; choose a rear/front exposed ID. Auto uses vendor AE; Adaptive calculates ISO/shutter at capture from a recent, converged AE baseline and sparse live luminance/temporal-difference statistics. Manual sets ISO and shutter (bounded to one second for this milestone). Live preview stays on automatic exposure; planned still settings are separately labelled. Manual focus, supported WB presets and rear OIS are available under Focus / WB / OIS. Actual still metadata is compared with requested exposure. A mismatch disables adaptive manual decisions for the active controller. Unsupported concurrent YUV session falls back to preview + JPEG. No semantic scene classification is claimed.

Capture stores the original HAL JPEG in DCIM/ProCamera via MediaStore on Android 10+. Android 9 uses app-specific pictures storage instead. JPEG orientation is requested using sensor and physical device angle. Portrait preview fits the rotated aspect ratio. Last photo opens the saved gallery image on Android 10+. Rule-of-thirds grid and luma histogram are overlays only.

## Device evidence and limitations

Camera Probe v0.2 user report verified concurrent 1440x1080 preview, 640x480 YUV and ~12.5MP stills on both exposed cameras, manual sensor controls, independent focus/WB/tone controls, rear OIS metadata, RAW container and three-frame JPEG burst. New integration needs physical validation, including simultaneous manual controls, orientation, gallery save, AF settling and lifecycle. Histogram is sampled and assumes approximate video-range normalization; motion is a coarse frame-difference proxy; no learned model. Adaptive is a first policy, not a calibrated exposure or motion estimator. No RAW saving, HDR fusion, LUT grading, cinematic crop or tap-focus in this foundation. No hidden vendor APIs.

## Build

JDK17, SDK35, Gradle8.9. CI runs exposure unit tests, assembles, lints and verifies APK signing. Debug certificates can vary between CI runs; same ID alone does not guarantee update compatibility. Preserve exported diagnostics/photos before removing an older installation. Production signing remains separate.

## Existing diagnostics

# Camera Probe v0.2.0

Offline Android Camera2 diagnostic. Keep the app foregrounded, aim at a non-private static scene and tap **Run All Tests**. The suite visits every public camera ID, using separate JPEG, RAW and preview+YUV+JPEG sessions. It runs manual exposure samples, OIS, two focus positions, AWB-off gains/matrix, a contrast tone curve, a three-frame Camera2 burst and repeated JPEG captures. RAW checks DNG container header only. YUV requires matching still timestamp. Metadata agreement does not establish optical or colorimetric accuracy. Unsupported modes are reported rather than forced. Export JSON after completion; no photos are uploaded. Cancel or backgrounding ends the sequence; partial results are retained.

Original per-camera controls remain. No network or storage permission. Report includes model/firmware and camera keys; review before sharing. Public Android APIs only. Maximum resolution, physical-only lens access, OEM extensions and image quality remain outside the suite. Focus settling and long-term performance require separate testing. 

Build with JDK17, SDK35, Gradle8.9 or use GitHub Actions. Debug builds can have different signing certificates; if Android refuses an update, preserve your previous exported report before removing the old diagnostic app. No release signing identity is committed.
