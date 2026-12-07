# Camera Probe v0.2.0

Offline Android Camera2 diagnostic. Keep the app foregrounded, aim at a non-private static scene and tap **Run All Tests**. The suite visits every public camera ID, using separate JPEG, RAW and preview+YUV+JPEG sessions. It runs manual exposure samples, OIS, two focus positions, AWB-off gains/matrix, a contrast tone curve, a three-frame Camera2 burst and repeated JPEG captures. RAW checks DNG container header only. YUV requires matching still timestamp. Metadata agreement does not establish optical or colorimetric accuracy. Unsupported modes are reported rather than forced. Export JSON after completion; no photos are uploaded. Cancel or backgrounding ends the sequence; partial results are retained.

Original per-camera controls remain. No network or storage permission. Report includes model/firmware and camera keys; review before sharing. Public Android APIs only. Maximum resolution, physical-only lens access, OEM extensions and image quality remain outside the suite. Focus settling and long-term performance require separate testing. 

Build with JDK17, SDK35, Gradle8.9 or use GitHub Actions. Debug builds can have different signing certificates; if Android refuses an update, preserve your previous exported report before removing the old diagnostic app. No release signing identity is committed.
