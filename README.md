# Jarvis on Mobile

**Jarvis on Mobile** is an open-source, **Android-only** (`minSdk 26`, `targetSdk 36`, `compileSdk 37`) voice-first AI assistant that lives quietly on your phone. Say your wake word and it listens completely offline, runs a fast local (or pluggable cloud) speech-to-text pipeline, thinks with any OpenAI-compatible AI model—or **Google AI Studio (`gemini-4-live`, recommended)**—speaks back with a built-in offline voice, and can actually operate your phone: opening apps, firing Android intents, reading and tapping screens, or calling remote MCP tools.

Built with **Kotlin** and a **Rust JNI core** (`rust_core`). Licensed under the **Apache License 2.0**.

> **Platform note:** Android only—no Windows, Linux, macOS, or iOS builds. Tested on Infinix Note 50 Pro (Android 16 / XOS).

## Recommended Setup (Fastest & Free Tier)

- **Recommended AI Provider:** **Google AI Studio**
- **Recommended Real-Time Model:** **`gemini-4-live`** *(Free Tier: 65,000 TPM, no RPM/RPD cap listed; data on Free Tier may be used to improve Google products)*
- **Production GA alternative:** **`gemini-live-1`** *(Free Tier: 5 RPM / 65,000 TPM / 20 RPD, 5 concurrent sessions; implicit context caching on paid tier)*
- **Cloud Speech-to-Text (optional):** Plug in any OpenAI-compatible `/v1/audio/transcriptions` endpoint (e.g. Groq, OpenAI, or a local Faster-Whisper server) via `CloudSttClient` + encrypted Keystore API key in `Prefs`—with automatic fallback to offline Whisper `small`.

## A Note from Me

> *hi. owner here. ima be completely honest. every single code segment and everything was vibe coded. I know nothing about code. this is the best I can do. this took a few days to be honest. the idea was from openAI skydive. what if a Android AI could control your phone and do things for you? then. this project was born. here's the stats*
> *time took: 4 days and only a few hours in real work time*
> *money used: 0. everything was coded by Gemini tasks helium on the free plan. a little bit of antigravity helium. and a little bit of sonnet 5.6 Claude.*
> *next plans for the project? I don't know. this might be the end of this project or I'll continue updating this. but it's pretty much all done.*

## What It Does

Say *"Jarvis, search YouTube for lo-fi beats"* or *"Jarvis, set a 10-minute timer"* and Jarvis handles the full loop hands-free:

1. **Always-on offline wake listener (Stage 1)** — Speech-gated Whisper `tiny.en` (~104 MB int8) stays local on your phone with zero cloud audio uploads and zero chime.
2. **Accurate transcription (Stage 2)** — Offline Whisper `small.en` (English-only) or `small` (multilingual) (~375 MB int8) via `sherpa-onnx`, **or** plug in any OpenAI-compatible **cloud STT** endpoint (`CloudSttClient`).
3. **AI reasoning & streaming tool loop** — Sends the text (and only requested screen context) to your configured OpenAI-compatible endpoint over HTTPS (or `http://localhost` for local servers like Ollama). Recommended real-time model: **`gemini-4-live`** on **Google AI Studio**.
4. **Instant voice replies** — Streams responses over SSE sentence-by-sentence directly into the bundled **offline Piper TTS** voice (`vits-piper-en_GB-alan-medium`, with Android TTS fallback), while pausing the mic so it never triggers on its own voice.

### Example Things You Can Ask

- *"Jarvis, search Google for today's weather."* (uses `open_intent` in one jump)
- *"Jarvis, navigate to the nearest coffee shop."* (`maps_navigate`)
- *"Jarvis, play some jazz on Spotify."* (`play_music`)
- *"Jarvis, set a 15-minute timer."* (`set_timer`)
- *"Jarvis, open Chrome and read what's on the screen."* (`open_app` + `read_screen`)
- *"Jarvis, tap the search bar and type mechanical keyboards."* (`click_element` + `type_text`)
- *"Jarvis, force-stop Instagram."* (optional Shizuku `close_app`)

## Built-In Tools & Capabilities

| Tool | What It Does | Requires |
| --- | --- | --- |
| `open_intent` | One-jump Android intents: Google Search, YouTube Search, Maps Search/Navigation, `https://` URLs, Settings, Timers, Alarms | Nothing extra |
| `open_app` / `play_music` | Launches installed apps (direct Intent first) and triggers music playback | Nothing extra |
| `read_screen` | Returns compact Accessibility JSON of visible UI elements (auto-bundled after action tools) | Accessibility Service |
| `click_element` / `type_text` / `submit` | Finds and interacts with on-screen buttons, labels, and text fields | Accessibility Service |
| `scroll_screen` / `press_back` / `go_home` | Navigates inside and between apps | Accessibility Service |
| `see_screen` | Opt-in screenshot capture via `AccessibilityService.takeScreenshot()` | Accessibility Service |
| `close_app` / `tap_xy` | Force-stops apps and sends raw coordinate taps | Shizuku (Optional) |
| `mcp__<server>__<tool>` | Calls tools on any connected Remote MCP server (with fail-closed approval) | Remote MCP server |

## Features

- **Stark-HUD Interface**
  - **Chat v2**: Arc-reactor hero card, chamfered glowing message bubbles, bot avatar badge, and docked capsule composer.
  - **Setup v2**: Dedicated holographic cards for Wake Listener, HUD Overlay & Voice, AI Brain, System & Permissions, and Remote MCP Servers.
  - **Listening Overlay**: System-level floating HUD with angular `J` emblem, stepped bevel frame, and 41-bar audio-reactive equalizer.
- **2-Stage Voice Pipeline (Offline + Optional Cloud STT)** — Whisper `tiny.en` wake listener + selectable `small.en` (English-only) or `small` (multilingual) command model via `sherpa-onnx`, plus pluggable OpenAI-compatible cloud STT (`CloudSttClient.kt`) with Keystore-encrypted API keys and offline fallback.
- **Bundled Offline Piper TTS + SSE Streaming** — Works offline out of the box with zero extra voice download, streaming sentences as soon as they arrive from the LLM.
- **Remote MCP (Streamable HTTP) + OAuth 2.1**
  - Zero-dependency JSON-RPC 2.0 client supporting `application/json` and `text/event-stream` (SSE) with `Mcp-Session-Id` tracking.
  - **OAuth 2.1 + mandatory PKCE (`S256`)** with RFC 9728 Protected Resource discovery, RFC 8414 / OIDC Authorization Server discovery, Dynamic Client Registration (RFC 7591), CSRF `state` verification, RFC 9207 `iss` checks, and automatic `refresh_token` rotation.
  - Strict tool namespacing (`mcp__<server_id>__<tool_name>`).
  - Fail-closed **MCP Permission Dialog**: *Yes* (allow once), *Yes and always (low)* (persisted allowlist managed in Setup), or *No and tell me what to do* (inline guidance sent back to the model).

## Minimum Specs & Requirements

| Requirement | Minimum | Recommended | Notes |
| --- | --- | --- | --- |
| **Platform** | Android only | Android 12–16 (`targetSdk 36`) | No Windows, Linux, macOS, or iOS builds. |
| **Android Version** | Android 8.0 (`minSdk 26`) | Android 12+ | Android 13+ locks Accessibility behind *Restricted Settings* for browser/file-manager sideloads. |
| **Architecture** | `arm64-v8a` or `armeabi-v7a` | `arm64-v8a` (mid-range or flagship SoC) | On-device Rust DSP + `sherpa-onnx` int8 models run on CPU. |
| **RAM** | 4 GB | 6 GB+ | Holds Stage 1 Whisper `tiny.en` (~104 MB), Stage 2 Whisper `small` (~375 MB), and Piper TTS in memory. |
| **Free Storage** | ~650 MB | 1 GB+ | Covers APK (with bundled Piper voice), `tiny.en` (~104 MB), and `small.en` or `small` (~375 MB). |
| **Internet** | Offline for wake / STT / TTS | Active connection for AI & MCP | Needed for OpenAI-compatible AI backends, Google AI Studio (`gemini-4-live`), cloud STT, and Remote MCP tools. |

> **Sideload tip (Android 13+):** Installing an APK directly from a browser or file manager triggers Android's **Restricted Settings** lock, which grays out the Accessibility toggle until you open **App Info → ⋮ → Allow restricted settings**. Installing through a session-based installer like **Obtainium** or `adb install` avoids that lock.

## Permissions & OS / OEM Differences

Core features—voice chat, `open_intent`, `open_app`, `play_music`, timers/alarms, offline Whisper + Piper TTS, and Remote MCP—work **without** Accessibility, Display Over Other Apps, or Shizuku.

| Permission | Required or Optional | Why It's Needed | OS & OEM Differences |
| --- | --- | --- | --- |
| **Microphone** (`RECORD_AUDIO`) | **Required** (for voice) | Captures audio locally for wake-word detection (`tiny.en`) and command transcription (`small` or optional cloud STT). | **Android 12+:** Shows the system mic indicator and privacy toggle. **Chinese OEMs (HyperOS, ColorOS, OriginOS, MagicOS):** May mute background mic unless **Autostart** and unrestricted battery are enabled. |
| **Notifications** (`POST_NOTIFICATIONS`) | **Required** (Android 13+) | Keeps the foreground wake-word service alive and surfaces status notifications. | **Android 13+:** Must be granted on first launch. **HyperOS / ColorOS / FuntouchOS:** Blocking notifications can cause the OS to terminate the background listener. |
| **Accessibility Service** | **Optional** (UI automation) | Lets Jarvis inspect screen layout (`read_screen`), click/type (`click_element`, `type_text`), scroll, go Back/Home, and take opt-in screenshots (`see_screen`). | **Android 13+ (all phones):** Locked behind **Restricted Settings** on direct browser/file-manager sideloads (**App Info → ⋮ → Allow restricted settings**). **HyperOS / MIUI, ColorOS, OriginOS, MagicOS, XOS:** Add multi-second confirmation dialogs and may silently unbind Accessibility after memory cleanup unless battery optimization is disabled. |
| **Display Over Other Apps** (`SYSTEM_ALERT_WINDOW`) | **Optional** | Draws the floating Stark-HUD orb and live captions over other apps. | **Xiaomi HyperOS / MIUI:** Requires **two** toggles—standard *Display over other apps* **and** *Display pop-up windows while running in the background* inside App Permissions. **ColorOS / OriginOS / FuntouchOS:** Often blocked by default for sideloaded APKs; if denied, voice replies still work without the floating orb. |
| **Battery / Autostart (Unrestricted)** | **Recommended** | Prevents Android Doze and OEM task killers from killing the wake listener. | **Stock Android / Pixel:** Set battery usage to *Unrestricted*. **Xiaomi, Oppo, OnePlus, Realme, Vivo, Honor, Huawei, Infinix/Tecno:** Enable **Autostart / Background Activity** and set battery to *No restrictions* (see [DontKillMyApp](https://dontkillmyapp.com/)). |
| **Shizuku** | **Optional** (power users) | Enables elevated actions (`force-stop` via `close_app` and raw coordinate taps via `tap_xy`) without root. | Uses **Wireless Debugging** (Android 11+) or ADB (Android 8–10). See the [Shizuku setup guide](https://shizuku.rikka.app/guide/setup.html) & [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku). **HyperOS / MIUI:** Enable *USB debugging (Security settings)* in Developer Options for simulated taps. **ColorOS / Realme UI:** Disable *Permission Monitoring* in Developer Options if Shizuku taps fail. |

### Setting up Shizuku (Optional)

1. Install Shizuku from the [RikkaApps/Shizuku GitHub repository](https://github.com/RikkaApps/Shizuku) (or follow the official [Shizuku setup guide](https://shizuku.rikka.app/guide/setup.html)).
2. Start Shizuku using **Wireless Debugging** (Android 11+), **ADB from a computer** (Android 8–10), or root.
3. Open **Jarvis on Mobile → Setup → System & Permissions**, tap **Shizuku (Optional)**, and grant permission when prompted.

## Security & Privacy Model

- **Local audio by default**: Microphone audio stays on-device for wake-word detection and Whisper transcription unless you opt into cloud STT. Only the transcribed text (and screen context/screenshots when an agent tool explicitly requests them) is sent to your configured AI endpoint.
- **Encrypted secrets at rest**: AI API keys, cloud STT API keys, MCP bearer tokens, OAuth access/refresh tokens, and metadata are encrypted with **Android Keystore (`AES/GCM/NoPadding`)**.
- **No cloud backups**: `android:allowBackup="false"` prevents encrypted secrets from being restored without their device-bound key.
- **HTTPS enforced**: Remote AI, cloud STT, and MCP endpoints must use `https://` (`http://` is permitted only for `localhost`, `127.0.0.1`, or `::1`). Embedded URL credentials (`user:pass@host`) are rejected.
- **Disabled by default**: Newly added MCP servers stay `enabled = false` until explicitly enabled.
- **Fail-closed approval**: Unhandled or timed-out MCP tool requests are automatically denied.
- **Hardened automation**: `shizuku_shell` stays disabled.

> **Heads up:** Avoid sending passwords, payment details, or private messages to cloud AI endpoints (note that Google AI Studio Free Tier data may be used to improve Google products).

## Setup on Device

1. Grab the latest APK from [GitHub Releases](https://github.com/kristofbaylosis0-wq/jarvis-on-mobile/releases) or [GitHub Actions](https://github.com/kristofbaylosis0-wq/jarvis-on-mobile/actions) (on Android 13+, install via **Obtainium** or `adb install` to skip *Restricted Settings*).
2. Open the **Setup** tab:
   - **Silent Wake Listener**: Grant Microphone + Notification permissions, set your wake word (e.g. `jarvis`), and tap **Start Silent Listener**.
   - **HUD Overlay & Voice**: Optionally grant *Display over other apps* and toggle **Jarvis Voice Reply (TTS)**.
   - **AI Brain**: Configure your provider—**Google AI Studio** with **`gemini-4-live`** is recommended (or any OpenAI-compatible endpoint / local `localhost` server).
   - **System & Permissions**: Download Stage 1 `tiny.en` (~104 MB) + Stage 2 Whisper `small.en` or `small` (~375 MB), and configure Accessibility / Shizuku / Battery optimization as needed.
   - **Remote MCP Servers**: Add an HTTPS MCP endpoint (saved disabled by default). Tap **OAuth** to sign in via `jarvismobile://oauth/callback` or supply a Bearer token, then tap **Enable**.

## Architecture Overview

| Component | Responsibility |
| --- | --- |
| `MainActivity.kt` | Chat v2, Setup v2, OAuth redirect handling (`singleTop`), capability checks, MCP management UI |
| `HudV2Views.kt` / `HudDrawables.kt` | Custom Canvas/Drawable Stark-HUD backdrop, reactor frames, tabs, composer, and buttons |
| `JarvisOrbView.kt` | Audio-reactive arc-reactor centerpiece and listening orb |
| `ModelManager.kt` / `WhisperTranscriber.kt` | Stage 1 `tiny.en` + Stage 2 `small.en` / `small` downloader and `sherpa-onnx` wrapper |
| `CloudSttClient.kt` | Zero-dependency OpenAI-compatible `/v1/audio/transcriptions` client (WAV PCM-16 upload, HTTPS-enforced) |
| `Prefs.kt` | Keystore AES-GCM secret storage, `gemini-4-live` default live model, and cloud STT config |
| `JarvisSpeaker.kt` | Bundled offline Piper TTS + Android TTS fallback with SSE sentence streaming queue |
| `JarvisAgent.kt` | OpenAI-compatible streaming chat completions loop and tool dispatch |
| `JarvisAccessibilityService.kt` | Compact `read_screen` JSON, click/type/scroll/navigation, and opt-in `see_screen` |
| `ShizukuHelper.kt` | Direct Intent launch first, with optional Shizuku `force-stop` and `tap_xy` |
| `McpStore.kt` / `McpClient.kt` | Keystore AES-GCM storage and zero-dependency Streamable HTTP JSON-RPC 2.0 + SSE client |
| `McpOAuthManager.kt` | OAuth 2.1 + PKCE (`S256`) discovery, DCR, callback validation, and token refresh |
| `McpApprovalManager.kt` / `McpApprovalDialog.kt` | Fail-closed approval bridge and Stark-HUD permission dialog |
| `McpManager.kt` | Tool discovery, namespacing, allowlist checks, and execution |
| `rust_core/` | JNI-backed Rust audio DSP, normalization, app matching, tool schemas, and system prompt |

## Build from Source

Requirements: Android SDK platform/build tools for API 37, JDK 17, Gradle, Rust stable with Android targets `aarch64-linux-android` and `armv7-linux-androideabi`, and `cargo-ndk`.

```bash
cd rust_core
cargo ndk -t arm64-v8a -t armeabi-v7a -o ../app/src/main/jniLibs build --release
cd ..
./gradlew assembleDebug
```

> Release builds should be signed with your own keystore stored outside git. Never commit signing keys, API keys, or OAuth tokens.

## Documentation & Contributing

- Remote MCP overview: [`docs/MCP.md`](docs/MCP.md)
- Release checklist: [`docs/RELEASE_CHECKLIST.md`](docs/RELEASE_CHECKLIST.md)
- Contributing & security: [`CONTRIBUTING.md`](CONTRIBUTING.md), [`SECURITY.md`](SECURITY.md)

## Known Limitations

- Android only; no desktop or iOS support.
- Chat history is kept in memory and resets on process restart.
- Accessibility automation depends on target-app UI structure.
- Offline model downloads do not yet verify pinned SHA-256 checksums.
- Pre-release debug APKs only—no production signing pipeline yet.

## License

Licensed under the [Apache License 2.0](LICENSE).
