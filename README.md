# v0.13.0 integration candidate

Includes v0.12 signature colour plus saved-photo crop suggestions from coarse contrast (no automatic cropping), optional gravity and gyroscope advisory guidance, and local original/processed comparison for newly saved MediaStore pairs (Android 10+). No sensor control changes; no internet permission. Release gate: persistent signer and physical device validation still required. RAW, HDR, multi-frame processing, automatic lens choice and fully redesigned UI are not implemented here. Candidate is not a stable release.

# v0.12.0 candidate — Signature Colour Engine

Original smooth film-inspired curves, selective foliage and sky hues, protected warm chroma, gamut compression, gentler dim looks and shared preview/still LUT. Bounded 8×8 still-only local light balancing when ISO is known and below 800, sufficient samples, no severe thermal status and non-dim creative profile; spatial detail is conservative. No semantic mask or recovered RAW detail. Native exposure and capture path unchanged except version and rendering-log fields. Candidate branch builds without publishing a release; production promotion requires visual acceptance and signing resolution. No user photographs committed.

# v0.11.0 — Regional photographic intelligence, stage 1

Adds 32×24 preview luminance percentile analysis, central/surrounding-region averages, near-white/clipped fractions and coarse edge-content diagnostics. Regional advice requires two adjacent frames with agreement and bounded brightness change. Bright-tail protection (−0.33 EV; −0.20 EV when a dark central region competes) and central-region exposure support (+0.20 EV with highlight headroom) are bounded relative to native AE, only when no existing compensation is active and outside dim scenes. Existing global highlight protection, motion limits, noise guard and fallback retained. Native preview remains unchanged; corrections affect still capture only. Logs distinguish requested and actual sensor changes, unchanged baseline and fallback; region statistics are coarse preview evidence, not semantic subject detection, raw clipping measurements or optical sharpness. Original and graded images remain separate. No photos or private logs committed. This is stage 1: gyro-based motion, calibrated sharpness, subject-aware local rendering, composition/cropping, RAW/HDR and signature look redesign remain separate. Same package, versionCode 12, versionName 0.11.0.

# v0.10.0 — Auto Pro sensor capture

Native repeating AE stays unchanged. Fresh aligned scene and converged AE permit bounded manual still exposure on supported lenses. ISO and shutter are chosen automatically. Actual AE mode, ISO, shutter, frame duration and sensitivity boost are checked. Failed or unverified requests disable sensor control for that lens for the engine lifetime. Synchronous rejection retries native; asynchronous failure reopens without reusing buffers. Existing grading and original preservation retained. No RAW/HDR or new LUTs. Device validation and persistent signing remain separate.

# Pro Camera v0.9.0 — Capture-first foundation

First stage of the product redesign. Viewfinder-first layout: restrained dark palette, circular tactile shutter, actual camera selector, grid and technical information in Settings, clear capture feedback. Existing GPU viewfinder, capture history, logs and original JPEG preservation retained. Capture readiness now considers reported moving lens, near-limit focus failures, and coarse scene-change/exposure blur risk. These are conservative advisories, not image sharpness measurements or verified distances. Capture remains available. Unknown data is not treated as a new positive guarantee. Face metadata may prioritize supported metering regions, but face-like objects cannot be identified as people; apply a neutral look rather than automatically naming it Portrait. Capture log records lens state, reported focus distance and motion validity. Camera acquisition and still rendering remain single-JPEG, native AE; no added AI models, automatic crop, RAW development or HDR. Same package, versionCode 10, versionName 0.9.0. Persistent signing still requires protected secrets.

# Pro Camera v0.8.1 — Live cinematic viewfinder

Android 13+ hardware-accelerated HWUI RuntimeShader on the camera-only viewfinder container. No camera surface or acquisition changes, no GPU readback. Shared 17^3 tetrahedral LUT lattice and adaptive tone construction with still processing; preview tone is based on sampled YUV statistics, still tone on the captured JPEG. 280 ms colour transitions, three matching tone observations and at least one second between updates; lower foliage threshold and consistent look selection. Native preview is available in Settings, on Android 9–12, on shader setup failure, or at severe thermal status (cool dwell before recovery). GPU application is not proof of visible device rendering; test actual viewfinder, capture agreement, lifecycle, performance and thermal behaviour on hardware. Still-only spatial detail/denoise are not simulated in the viewfinder. No framing or RAW expansion, no AI models or network permission. Same package, versionCode 9, versionName 0.8.1. Persistent signing remains dependent on protected secrets.

# Pro Camera v0.8.0 — Photographic Rendering

Single-frame, deterministic offline finishing of the original HAL JPEG. Original is saved first. Encoded sRGB luminance curve adapts to shadow/highlight statistics; a bounded equal-channel shift preserves RGB differences and limits gamut clipping. Fine edge-aware low-gradient luma denoise is ISO-dependent, with conservative mid-gradient detail and wider-radius local contrast, not semantic subject segmentation or multi-frame noise removal. Tetrahedral LUT v4 uses selective green/blue saturation and more open cinematic shadows. Portrait profile retains conservative colour and detail. Original and separate grade remain full supported dimensions; selected exposure/EXIF and orientation preserved as before. CPU processing is row-buffer bounded, runs off the camera thread, bypasses spatial processing at severe thermal status on Android 10+. Strength 0/Off skips grading. Capture metadata records rendering parameters. No RAW recovery, full-screen GPU preview, automatic crop, or physical quality superiority claimed. Thumbnail uses same LUT but does not simulate spatial or adaptive tone processing. v0.8.1 GPU rendering is separate. Package unchanged, versionCode 8; persistent signing still needs protected secrets.

# Pro Camera v0.7.0 — Intelligent Capture & Subject

Automatic only. Readiness uses actual AE, AF and AWB states plus a fresh LUT and 450 ms dwell; fixed-focus lenses and no-analysis fallback are handled. Low light/unreported metadata never falsely count as ready; capture remains available. No guaranteed perfect photo. Camera2 SIMPLE face detection only when the device advertises request/result support; the HAL implementation is proprietary and may use internal algorithms. No AI models, identity, landmark analysis, beauty scoring, face coordinate logging or network calls in the app. Stable face rectangles prioritize supported native AF/AE metering regions; groups use the union of visible rectangles. Conservative Portrait LUT (no retouching), margin guidance and automatic return to general scene. Tap viewfinder for temporary AF/AE region priority using the portrait transform and sensor crop; actual focus confirmation comes from reported overlapping AF region and focused metadata, not the tap. A capability-gated AF trigger is cancelled on expiry. Hardware may reject requests and revert to native metering. Orientation/mirroring and region response need physical verification. Last photo opens technical details and optionally gallery; history contains up to 30 recent local capture records (not an image browser); old data without fields displays unknown. Original and grade retained. No full-screen GPU graded preview or automatic crop; live look sample retained to protect stable preview.

Same package, versionCode 7, signature comparison against v0.6. Persistent signing requires protected secrets; do not commit keys. Device installation and subject tests pending.

# Pro Camera v0.6.0 — Stable Automatic Pro

Replaces the v0.5 periodic native/manual exposure switching with continuous native AE in the main camera preview AND still capture. No manual sensor writes in the main engine; diagnostic manual tests are unchanged. A scene-held, conservative AE compensation bias is optional and quantized to advertised hardware steps. Smooth statistics, a normalized 4x3 luminance structure signature, exposure-product proxy, 6-sample persistence, minimum hold and post-adjustment settling/rebase avoid periodic pumping and profile changes from minor exposure fluctuations. The underlying native AE still controls actual ISO/shutter and convergence; this is not a calibrated light meter. Strong dim scenes may receive a small positive bias; bright clipped scenes may receive a small negative bias. If unsupported or rejected, native AE remains. Preserve native AF/AWB/OIS and high-quality still noise reduction. Capture requests AE lock only when recently converged and supported; log preview and actual capture metadata, actual compensation and lock status. Freeze fresh selected LUT/profile/strength/dim for JPEG processing. Preserve original and separate graded JPEG. Main viewfinder remains native; live graded thumbnail is approximate. No AI, network permissions, RAW development, automatic framing, or full-screen graded preview. Actual stability and low-light improvement require physical validation.

## Release signing

Same package, versionCode 6. Persistent signing workflow remains available, but protected secrets are not provisioned by this change. No key committed. Compare actual signer to v0.5 and publish SIGNING.txt; temporary-debug APK is not guaranteed update-compatible. Do not uninstall before preserving local data. Secure key provisioning and possibly a one-time migration are still needed.

# Pro Camera v0.5.0 — Automatic Pro

Main screen is automatic only. Select lens, point, capture. Settings contains hardware diagnostics, capture-log export and reconnect. No manual exposure or colour controls on the camera screen. Actual ISO/shutter, AF/AWB and OIS metadata are read-only.

Preview uses native AE for a stable baseline, applies bounded manual ISO/shutter automatically for up to four seconds, then reacquires AE; early remetering for lighting/motion changes. Two matching capture results are needed before calling the manual preview applied. Repeated metadata mismatch or request error returns to native AE. Focus and WB use native continuous AF/AWB where available; OIS enabled when supported. Motion is approximate and periodic remetering may be visible. This is not a calibrated or device-validated controller yet.

Automatic colour selection and intensity use sampled YUV colour and luminance, three-vote hysteresis and a small 96x72 live graded sample. Main viewfinder is native/ungraded, not a full GPU LUT preview. Approximate YUV conversion and JPEG processing may differ; selected look is frozen at capture when fresh. Originals remain preserved. No automatic framing, RAW recovery or multi-frame HDR.

## Signing and install updates

Application ID unchanged; version code 5. CI supports persistent signing only when all five protected GitHub Actions secrets are configured: PRO_CAMERA_KEYSTORE_B64, PRO_CAMERA_STORE_PASSWORD, PRO_CAMERA_KEY_ALIAS, PRO_CAMERA_KEY_PASSWORD, PRO_CAMERA_SIGNER_SHA256. The keystore is decoded only into runner temporary storage and deleted after use; it must never be committed or included in artifacts. The fingerprint must be the expected SHA-256 certificate digest. If any secret is supplied but not all, the build fails. With none supplied, the APK is explicitly temporary-debug signed. CI verifies signer and package and compares previous released APK signer. SIGNING.txt accompanies each release. A new signing key cannot update an installation signed with an unrelated old key; preserve data and migrate once if necessary. Never disable Android signature checks. Future updates need the same securely retained key and increasing version codes. Update comparison checks certificate identity, not physical installation.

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
