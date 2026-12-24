# Jarvis on Mobile (Android Only)

A Kotlin + Rust **Android-only** voice assistant with offline speech recognition, optional AI tool calling, Accessibility automation, and optional Shizuku app control.

> **Experimental preview — Android only.** Jarvis supports Android devices only (no Windows, Linux, macOS, or iOS builds). This project is not yet a security-audited or stable release. Review permissions and data handling before installing.

## Features
- Offline Vosk wake-word detection and sherpa-onnx Whisper command transcription.
- Local app launching and basic commands without an AI API key.
- OpenAI-compatible AI endpoints for tool calling.
- Screen reading and UI interaction through Android Accessibility.
- Optional Shizuku force-stop support.
- Custom HUD and Android text-to-speech.

## Compatibility (Android Only)
- **Platform:** Android only (Windows, Linux, macOS, and iOS are not supported).
- **Minimum Android:** Android 8.0 (API 26).
- **Target SDK:** 36; **compile SDK:** 37.
- **Native ABIs:** `arm64-v8a` and `armeabi-v7a`.
- Background microphone behavior and battery restrictions vary across Android versions and device manufacturers.

## Security and privacy
- **Microphone:** When voice listening is active, audio is captured for local wake-word detection and command transcription. Android may show microphone privacy indicators and a foreground-service notification. Quiet operation does not mean the microphone is inactive.
- **AI provider:** Requests and relevant conversation context are sent to the configured endpoint. Accessibility text and screenshots requested by the agent may also be transmitted. The endpoint operator’s retention policy applies.
- **API key:** Stored using AES-GCM encryption with a key held by Android Keystore. The secret is device-bound and may be lost if app data is cleared or the app is reinstalled.
- **Accessibility:** Can inspect visible UI and click, type, scroll, Back, and Home. Enable only if you understand this access.
- **Shizuku:** Optional; currently used for force-stopping apps. Arbitrary model-supplied shell execution is disabled on this branch.
- **Network:** Remote AI endpoints must use HTTPS. HTTP is allowed only for localhost development endpoints.
- **Backup:** Android backup is disabled so encrypted settings are not restored without their device-bound key.

You can stop listening in Jarvis, disable Accessibility in Android Settings, revoke Shizuku permission in Shizuku, or clear app data. Do not send passwords, payment information, private messages, or other sensitive data to an AI endpoint.

## Setup
1. Install a trusted Android debug APK from GitHub Actions.
2. Open Jarvis and visit **Setup**.
3. Download the offline Vosk and Whisper models.
4. Optionally configure an OpenAI-compatible endpoint, model, and API key. Use HTTPS for remote providers; localhost HTTP is supported for local development.
5. Grant microphone and notification permissions when prompted.
6. Enable Accessibility only if you want on-screen automation.
7. Start Shizuku and grant permission only if you need force-stop support.

## Build from source
Requirements: Android SDK platform/build tools for API 37, JDK 17, Gradle 9.4.1, Rust stable with Android targets `aarch64-linux-android` and `armv7-linux-androideabi`, and `cargo-ndk`.

```bash
cd rust_core
cargo ndk -t arm64-v8a -t armeabi-v7a -o ../app/src/main/jniLibs build --release
cd ..
gradle :app:assembleDebug
```

GitHub Actions builds a debug APK on pushes and pull requests to `main`, and on manual runs. Debug artifacts are for testing, not production-signed releases.

## Project layout
- `app/` — Android UI, voice services, Accessibility, and Shizuku integration.
- `rust_core/` — JNI-backed Rust normalization, app matching, tool schemas, and system prompt.
- `.github/workflows/` — CI build workflow.

## Known limitations
- Android only; no desktop or iOS support.
- Experimental; not audited for security or broad device compatibility.
- Chat history is in-memory and is not durable across process restarts.
- Accessibility automation depends on target-app UI structure.
- Offline model downloads do not yet have pinned SHA-256 checksums.
- No production signing/release pipeline yet.

## Contributing
See [CONTRIBUTING.md](CONTRIBUTING.md) and [SECURITY.md](SECURITY.md). Never commit API keys, signing material, model files, private screenshots, or build output.

## License
No license has been selected. Until one is added, normal copyright restrictions apply; do not assume the code is licensed for redistribution or modification.
