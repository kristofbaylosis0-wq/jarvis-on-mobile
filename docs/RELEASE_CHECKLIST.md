# Release Checklist — Jarvis on Mobile (Android)

## Shipped in v1.0.0
- [x] GitHub Release `v1.0.0` published with `Jarvis.apk` (Apache 2.0 `LICENSE`)
- [x] Security hardening (`android:allowBackup="false"`, HTTPS-only endpoints, `shizuku_shell` disabled, Keystore AES-GCM)
- [x] Remote MCP Streamable HTTP client, fail-closed approval gate & OAuth 2.1 + PKCE (`S256`) (`jarvismobile://oauth/callback`)
- [x] Stark-HUD v2 UI (Chat v2, Setup v2, Listening overlay with 41-bar equalizer, MCP Permission dialog)
- [x] Two-stage Whisper voice pipeline (`tiny.en` + `small.en` / `small` int8, ~375 MB) & bundled Piper TTS with SSE streaming sentence queue
- [x] One-jump `open_intent` tool with auto-bundled `read_screen`, compact screen JSON, re-wired `see_screen`, and optional Shizuku (`close_app`, `tap_xy`)
- [x] README updated with minimum specs, permissions & OS/OEM table, Android 13+ sideload tips, and Shizuku setup links

## Completed on `main` for v2.0
- [x] Pluggable Cloud Speech-to-Text client (`CloudSttClient.kt`) with offline Whisper fallback
- [x] Recommended Google AI Studio + `gemini-4-live` defaults & dual-model prefs (`Prefs.kt`)
- [x] `VoiceModePolicy.kt` dual-model router (auto-skips local Piper / Android TTS when Talking Mode uses a native live audio model like `gemini-4-live`, `gemini-live-1`, or `gpt-live-1.2`)
- [x] Zero-LLM `LocalFastPath.kt` (~10–50 ms instant commands + *"stop"* barge-in) & OEM-aware `OemPermissionHelper.kt`
- [x] Wired `LocalFastPath` and `VoiceModePolicy` into `JarvisAgent.kt`

## Remaining for v2.0
- [ ] Add `GeminiLiveClient.kt` WebSocket client (`BidiGenerateContent`) for native audio streaming in Talking Mode
- [ ] Wire `CloudSttClient` + `isTalkingMode` into `VoiceWakeService.kt` Stage 2
- [ ] Add Setup UI controls for Talking Mode (2nd model URL/model/key), Cloud STT toggle/endpoint, and `OemPermissionHelper` shortcuts
- [ ] Update remaining `(~1 GB)` / `(~200 MB)` UI download labels to `(~375 MB)`
- [ ] Generate & securely back up a release signing keystore (never commit to git)
- [ ] Run R8/ProGuard release APK smoke test and end-to-end device test (including `jarvismobile://oauth/callback`, Talking Mode native audio, and Cloud STT fallback)
