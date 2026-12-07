# v0.3.0 validation plan

Use the GitHub Actions run for exact compilation, lint, unit test and signature status. Physical camera testing pending. Acceptance: first-launch permission, rear/front switch, correct portrait preview, correctly oriented saved JPEG, gallery open, histogram, auto/adaptive/manual requests, metadata agreement, focus/WB/OIS, background/foreground, diagnostics launch and return, repeated captures and offline use. Low-light policy is uncalibrated. Android 9 storage fallback is app-specific. Keep photos local unless explicitly shared.

# Validation v0.2.0

Vault revision 416f06722d888905f2edf7fea123a99331e1f41e. Camera2 engineering, capability detection, device validation and camera optics engineering. Build/lint/signature and artifact publication verified independently through GitHub Actions for the exact commit; check the run before claiming success. Physical test results pending. The suite is bounded to three manual exposure samples, three burst images and three repeat captures per camera. Reports distinguish metadata/headers/bounds checks from optical, color and image quality proof. Cancellation/backgrounding preserves partial evidence. No OEM private controls or network use.
