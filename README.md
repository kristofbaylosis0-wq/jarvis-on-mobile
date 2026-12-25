# Jarvis on Mobile

**Jarvis on Mobile** is an **Android-only** (`minSdk 26`, `targetSdk 36`, `compileSdk 37`) voice-first AI assistant with an always-on offline wake listener, a Stark-inspired holographic HUD, local speech recognition and synthesis, Accessibility automation, optional [Shizuku](https://github.com/RikkaApps/Shizuku) elevated actions, and **OAuth 2.1 + PKCE** remote MCP tool support.

Built with **Kotlin** and a **Rust JNI core** (`rust_core`). Licensed under the **Apache License 2.0**.

## Features

- **2-Stage Offline Wake Word & Speech-to-Text** — Speech-gated Whisper `tiny.en` wake listener (~104 MB int8) paired with Whisper `small.en` (English-only) or `small` (multilingual) command transcription (~375 MB int8) via `sherpa-onnx`. Zero chime, configurable wake word applied live.
- **Bundled Offline Voice Reply (TTS)** — Built-in Piper TTS (`vits-piper-en_GB-alan-medium`) bundled in APK assets with Android TTS fallback and **SSE sentence-by-sentence streaming** for low-latency spoken replies.
- **Stark-HUD Interface**
  - **Chat v2**: Arc-reactor hero card, chamfered glowing message bubbles, bot avatar badge, and docked capsule composer.
  - **Setup v2**: Holographic emblem cards for Wake Listener, HUD Overlay & Voice, AI Brain, Android-only System & Permissions, and Remote MCP Servers.
  - **Listening Overlay**: System-level floating HUD with angular `J` emblem, stepped bevel frame, and 41-bar audio-reactive equalizer.
- **OpenAI-Compatible AI Brain** — Works with any OpenAI-compatible chat completions endpoint (cloud or local `localhost` servers like Ollama) with SSE streaming and tool-calling loops.
- **Android Automation** — One-jump `open_intent` shortcuts (Google Search, YouTube Search, Maps Search/Navigation, HTTPS URLs, Settings, Timers, Alarms), **Accessibility Service** (`read_screen`, `click_element`, `type_text`, `scroll_screen`, `press_back`, `go_home`, opt-in `see_screen`), and **optional Shizuku** (`force-stop`, raw `tap_xy`). Privileged shell execution stays disabled for safety.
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
| **Internet** | Offline for wake / STT / TTS | Active connection for AI & MCP | Needed for OpenAI-compatible AI backends and Remote MCP tools. |

> **Sideload tip (Android 13+):** Installing an APK directly from a browser or file manager triggers Android's **Restricted Settings** lock, which grays out the Accessibility toggle until you open **App Info → ⋮ → Allow restricted settings**. Installing through a session-based installer like **Obtainium** or `adb install` avoids that lock.

## Permissions & OS / OEM Differences

Core features—voice chat, `open_intent`, `open_app`, `play_music`, timers/alarms, offline Whisper + Piper TTS, and Remote MCP—work **without** Accessibility, Display Over Other Apps, or Shizuku.

| Permission | Required or Optional | Why It's Needed | OS & OEM Differences |
| --- | --- | --- | --- |
| **Microphone** (`RECORD_AUDIO`) | **Required** (for voice) | Captures audio locally for wake-word detection (`tiny.en`) and command transcription (`small`). | **Android 12+:** Shows the system mic indicator and privacy toggle. **Chinese OEMs (HyperOS, ColorOS, OriginOS, MagicOS):** May mute background mic unless **Autostart** and unrestricted battery are enabled. |
| **Notifications** (`POST_NOTIFICATIONS`) | **Required** (Android 13+) | Keeps the foreground wake-word service alive and surfaces status notifications. | **Android 13+:** Must be granted on first launch. **HyperOS / ColorOS / FuntouchOS:** Blocking notifications can cause the OS to terminate the background listener. |
| **Accessibility Service** | **Optional** (UI automation) | Lets Jarvis inspect screen layout (`read_screen`), click/type (`click_element`, `type_text`), scroll, go Back/Home, and take opt-in screenshots (`see_screen`). | **Android 13+ (all phones):** Locked behind **Restricted Settings** on direct browser/file-manager sideloads (**App Info → ⋮ → Allow restricted settings**). **HyperOS / MIUI, ColorOS, OriginOS, MagicOS, XOS:** Add multi-second confirmation dialogs and may silently unbind Accessibility after memory cleanup unless battery optimization is disabled. |
| **Display Over Other Apps** (`SYSTEM_ALERT_WINDOW`) | **Optional** | Draws the floating Stark-HUD orb and live captions over other apps. | **Xiaomi HyperOS / MIUI:** Requires **two** toggles—standard *Display over other apps* **and** *Display pop-up windows while running in the background* inside App Permissions. **ColorOS / OriginOS / FuntouchOS:** Often blocked by default for sideloaded APKs; if denied, voice replies still work without the floating orb. |
| **Battery / Autostart (Unrestricted)** | **Recommended** | Prevents Android Doze and OEM task killers from killing the wake listener. | **Stock Android / Pixel:** Set battery usage to *Unrestricted*. **Xiaomi, Oppo, OnePlus, Realme, Vivo, Honor, Huawei, Infinix/Tecno:** Enable **Autostart / Background Activity** and set battery to *No restrictions* (see [DontKillMyApp](https://dontkillmyapp.com/)). |
| **Shizuku** | **Optional** (power users) | Enables elevated actions (`force-stop` via `close_app` and raw coordinate taps via `tap_xy`) without root. | Uses **Wireless Debugging** (Android 11+) or ADB (Android 8–10). See the [Shizuku setup guide](https://shizuku.rikka.app/guide/setup.html) & [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku). **HyperOS / MIUI:** Enable *USB debugging (Security settings)* in Developer Options for simulated taps. **ColorOS / Realme UI:** Disable *Permission Monitoring* in Developer Options if Shizuku taps fail. |

### Setting up Shizuku (Optional)

1. Install Shizuku from the [RikkaApps/Shizuku GitHub repository](https://github.com/RikkaApps/Shizuku) (or follow the official [Shizuku setup guide](https://shizuku.rikka.app/guide/setup.html)).
2. Start Shizuku using **Wireless Debugging** (Android 11+), **ADB from a computer** (Android 8–10), or root.
3. Open **Jarvis on Mobile → Setup → System & Permissions**, tap **Shizuku (Optional)**, and grant permission when prompted.

## Security Model

- **Encrypted secrets at rest**: API keys, MCP bearer tokens, OAuth access/refresh tokens, and metadata are encrypted with **Android Keystore (`AES/GCM/NoPadding`)**.
- **No cloud backups**: `android:allowBackup="false"`.
- **HTTPS enforced**: Remote AI and MCP endpoints must use `https://` (`http://` is permitted only for `localhost`, `127.0.0.1`, or `::1`). Embedded URL credentials (`user:pass@host`) are rejected.
- **Disabled by default**: Newly added MCP servers stay `enabled = false` until explicitly enabled.
- **Fail-closed approval**: Unhandled or timed-out MCP tool requests are automatically denied.
- **Hardened automation**: `shizuku_shell` stays disabled.

## Setup on Device

1. Install the APK (tested on Infinix Note 50 Pro, Android 16 / XOS; use **Obtainium** or `adb install` on Android 13+ to avoid Restricted Settings).
2. Open the **Setup** tab:
   - **Silent Wake Listener**: Grant Microphone + Notification permissions, set your wake word (e.g. `jarvis`), and tap **Start Silent Listener**.
   - **HUD Overlay & Voice**: Optionally grant *Display over other apps* and toggle **Jarvis Voice Reply (TTS)**.
   - **AI Brain**: Enter your OpenAI-compatible endpoint URL, model name, and API key (optional for `localhost`).
   - **System & Permissions**: Download Stage 1 `tiny.en` (~104 MB) + Stage 2 Whisper `small.en` or `small` (~375 MB), and configure Accessibility / Shizuku / Battery optimization as needed.
   - **Remote MCP Servers**: Add an HTTPS MCP endpoint (saved disabled by default). Tap **OAuth** to sign in via `jarvismobile://oauth/callback` or supply a Bearer token, then tap **Enable**.

## Architecture Overview

| Component | Responsibility |
| --- | --- |
| `MainActivity.kt` | Chat v2, Setup v2, OAuth redirect handling (`singleTop`), capability checks, MCP management UI |
| `HudV2Views.kt` / `HudDrawables.kt` | Custom Canvas/Drawable Stark-HUD backdrop, reactor frames, tabs, composer, and buttons |
| `JarvisOrbView.kt` | Audio-reactive arc-reactor centerpiece and listening orb |
| `ModelManager.kt` / `WhisperTranscriber.kt` | Stage 1 `tiny.en` + Stage 2 `small.en` / `small` downloader and `sherpa-onnx` wrapper |
| `JarvisSpeaker.kt` | Bundled offline Piper TTS + Android TTS fallback with SSE sentence streaming queue |
| `JarvisAgent.kt` | OpenAI-compatible streaming chat completions loop and tool dispatch |
| `JarvisAccessibilityService.kt` | Compact `read_screen` JSON, click/type/scroll/navigation, and opt-in `see_screen` |
| `ShizukuHelper.kt` | Direct Intent launch first, with optional Shizuku `force-stop` and `tap_xy` |
| `McpStore.kt` / `McpClient.kt` | Keystore AES-GCM storage and zero-dependency Streamable HTTP JSON-RPC 2.0 + SSE client |
| `McpOAuthManager.kt` | OAuth 2.1 + PKCE (`S256`) discovery, DCR, callback validation, and token refresh |
| `McpApprovalManager.kt` / `McpApprovalDialog.kt` | Fail-closed approval bridge and Stark-HUD permission dialog |
| `McpManager.kt` | Tool discovery, namespacing, allowlist checks, and execution |

## Build & Documentation

- Remote MCP overview: [`docs/MCP.md`](docs/MCP.md)
- Release checklist: [`docs/RELEASE_CHECKLIST.md`](docs/RELEASE_CHECKLIST.md)
- Contributing & security: [`CONTRIBUTING.md`](CONTRIBUTING.md), [`SECURITY.md`](SECURITY.md)

Build via Gradle:

```bash
cd rust_core
cargo ndk -t arm64-v8a -t armeabi-v7a -o ../app/src/main/jniLibs build --release
cd ..
./gradlew assembleDebug
```

> Release builds should be signed with your own keystore stored outside git. Never commit signing keys, API keys, or OAuth tokens.

## License

Licensed under the [Apache License 2.0](LICENSE).
