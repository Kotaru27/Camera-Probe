# v0.13 acceptance

Unit tests cover quiet margins, flat/invalid images, motion and orientation fallback. Device checks required: rotate and tilt while holding camera, compare stationary/moving readiness hints, verify no permission or sensor fallback failures, capture a new pair and toggle original/processed in history, reopen after restart, deleted-image fallback, compare original integrity and processing latency. Verify physical lens, focus, colour and capture regressions. No claims of completed device acceptance or stable signing.

# v0.12 candidate validation

Retain all existing tests. New tests cover 32 neutral ramps, dark-scene restraint, automatic strength, bounded local light fields and shared preview transforms. Local lighting and detail are still-only; GPU parity needs device testing. Desktop sample comparisons are global transform prototypes (not phone captures); ISO not known for all samples. Signer continuity remains unresolved; build artifacts are not an approved release. Do not lower existing quality gates.

# v0.11.0 acceptance

Eight new regional unit tests cover invalid grids, uniform scenes, central-region support, competing highlights, temporal agreement, two synthetic daylight baselines inspired by prior verified captures (not raw-frame replays), bounded correction and no double-counting regional EV. Retain prior unit tests and CI automatic-only checks. Device acceptance: export logs for bright sky, backlit object, stationary daylight, moving subject and indoor low light; inspect actual_sensor_change, matched, requested_correction_ev, regional_advice, and preview/capture delta. Verify no false brightening of sky, no clipping/blur regression against stock Auto, no excessive latency, stable preview and native fallback. Regional edge proxies must not be represented as a sharpness score. Persistent signing and physical device quality remain unresolved.

# v0.10 acceptance

Seven exposure-policy tests and prior regression suite. Validate native repeating preview, still-only sensor control, metadata matching, fallback and original preservation. On device compare matched stock Auto and Auto Pro photographs, confirm requested/actual ISO and shutter per lens and inspect motion, flicker, clipping, detail, AWB, latency and recovery. Matching requests do not prove photographic superiority.

# v0.9 validation and quality gates

Keep existing regression suite and add five tests for quality hint boundaries, moving lens, near-focus advice, motion/exposure risk, conservative face look, and readiness reset. Preserve original-save-before-grade, native AE and no internet permission. Proposed physical acceptance gates (not measured): test five paired captures per scene against the Vivo stock camera under matched framing/light; at least 4/5 visually sharp stationary subjects in ordinary light; assess close-focus, motion, indoor noise, highlights and color separately. No objective superiority claim without matched baseline. Verify viewfinder layout on small and large devices, TalkBack labels, shutter responsiveness, lens switch, grid/diagnostics access, permission denial, lifecycle and preview consistency. Compare install signer against v0.8.1. Full RAW/HDR and automatic framing deferred until capabilities and physical quality baseline are verified.

# v0.8.1 validation

CI retains all prior checks and adds four pure JVM tests for shared tone/atlas, identity layout, thermal hysteresis and shared foliage classification. Shader syntax/driver rendering, live transition, orientation, touch mapping, actual preview-to-JPEG appearance, memory and thermal performance require Android hardware testing. No claim of runtime GPU validation from Kotlin compilation. Compare signer to v0.8.0, preserve original JPEG first, verify release publication.

# v0.8 verification

Eight new pure JVM tests: monotonic tone ramp/endpoints, adaptive shadows/shoulder/ISO, thermal fallback, zero-strength identity, synthetic flat-field denoise and strong-edge preservation, tiny and flat frames, gamut bounds and RGB difference preservation, in-place row ring equivalence. Retain all existing LUT, exposure, readiness and subject tests and automatic-only CI checks. Physical validation still required: matched original/grade pairs, mixed light, fine texture, low-light noise, portrait colour, repeated capture latency, memory, thermal fallback and installation. Synthetic tests are not measured photographic quality. No supplied photos committed. Full-screen preview deliberately deferred.

# v0.7 validation

Eight subject/readiness policy tests: dwell, low light, missing metadata and fallback, coordinate round trips, crop bounds, face union, margin guidance, region overlap, missing-sample reset and jitter. Existing exposure/LUT/stability tests preserved. CI must pass compilation, lint, tests, signature, checksum and release publication. Physical checks: upright/mirrored tap mapping, face detection availability and actual metering response, continuous focus, multiple faces, subject entry/exit, low light, capture readiness, original/grade saving, photo details, lens/lifecycle and fallback. No face coordinates or identifiers exported. Full-screen GPU preview deferred; no claim of device validation or fixed update signer.

# v0.6 verification

Regression policy tests cover 60-second stationary scene, profile threshold jitter, meaningful lighting/structure change, compensation-induced transient, short disturbances, invalid/unconverged data, range bounds and brightness-normalized signature. Existing LUT/exposure tests retained. Main engine uses AE_ON for preview and capture; no periodic timer-based AE mode switch. Verify actual CI results before delivery. Device acceptance pending: stationary 30+ seconds, lighting transition, exposure/lut readout, metadata/preview-to-capture agreement, rear/front switch, original/grade saves, diagnostic module, low-light and lifecycle. Native AE may itself fluctuate. Full-screen LUT rendering and permanent signing not claimed.

# v0.5 validation

CI runs previous tests plus five AutoPreviewPolicy tests, compile/lint/assembly, signature/package checks, previous-release signer comparison and gated APK publication. Device tests still needed: native AE convergence, preview manual request agreement, remeter on lighting change, lack of excessive brightness pumping, capture while metering, switch cameras, pause/resume, look thumbnail orientation, original and grade export, diagnostics and actual APK upgrade. Persistent signing is conditional on securely provisioned repository secrets; do not claim it is enabled without SIGNING.txt evidence. No private signing material committed.

# v0.4 verification

CI must pass Kotlin compilation, unit tests, lint, APK assembly and signature verification. Added exposure fallback/low-light tests and generated LUT tests (identity, gray neutrality/monotonicity, monochrome, automatic selection and invalid profile). No claim of physical validation. Verify original/graded pairs, strength 0, all profiles, orientation, failed grade fallback, low-light motion, export log and repeated captures. User photo uploads are not included in repository.

# v0.3.0 validation plan

Use the GitHub Actions run for exact compilation, lint, unit test and signature status. Physical camera testing pending. Acceptance: first-launch permission, rear/front switch, correct portrait preview, correctly oriented saved JPEG, gallery open, histogram, auto/adaptive/manual requests, metadata agreement, focus/WB/OIS, background/foreground, diagnostics launch and return, repeated captures and offline use. Low-light policy is uncalibrated. Android 9 storage fallback is app-specific. Keep photos local unless explicitly shared.

# Validation v0.2.0

Vault revision 416f06722d888905f2edf7fea123a99331e1f41e. Camera2 engineering, capability detection, device validation and camera optics engineering. Build/lint/signature and artifact publication verified independently through GitHub Actions for the exact commit; check the run before claiming success. Physical test results pending. The suite is bounded to three manual exposure samples, three burst images and three repeat captures per camera. Reports distinguish metadata/headers/bounds checks from optical, color and image quality proof. Cancellation/backgrounding preserves partial evidence. No OEM private controls or network use.

Build #7: 13/14 tests passed; gray neutrality/monotonicity failed. Root cause: trilinear interpolation mixes off-axis coloured samples into the neutral diagonal. LUT v2 uses tetrahedral interpolation aligned to the neutral diagonal. Existing test assertions unchanged. The publish job is gated on the entire build job and independently rechecks the artifact checksum. Debug prerelease only, not a production release.
