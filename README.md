# Jarvis on Mobile

**Jarvis on Mobile** is an **Android-only** (`minSdk 26`, `targetSdk 36`, `compileSdk 37`) voice-first AI assistant with an always-on offline wake listener, a Stark-inspired holographic HUD, local speech recognition, privileged Android automation, and **OAuth 2.1 + PKCE** remote MCP tool support.

Built with **Kotlin** and a **Rust JNI core** (`rust_core`).

## Features

- **Offline Wake Word & Speech-to-Text** — Silent wake-word detection (Vosk) paired with local Whisper `base.en` transcription via `sherpa-onnx`. Zero chime, configurable wake word applied live.
- **Stark-HUD Interface**
  - **Chat v2**: Arc-reactor hero card, chamfered glowing message bubbles, bot avatar badge, and docked capsule composer.
  - **Setup v2**: Holographic emblem cards for Wake Listener, HUD Overlay & Voice, AI Brain, Android-only System & Permissions, and Remote MCP Servers.
  - **Listening Overlay**: System-level floating HUD with angular `J` emblem, stepped bevel frame, and 41-bar audio-reactive equalizer.
  - **Offline Voice Reply (TTS)**: Optional spoken replies directly on device.
- **OpenAI-Compatible AI Brain** — Works with any OpenAI-compatible chat completions endpoint (cloud or local `localhost` servers like Ollama). Supports tool-calling loops while preserving provider metadata.
- **Android Automation** — Built-in tool execution using Android Intents, **Accessibility Service**, and **Shizuku** (privileged shell remains disabled for safety).
- **Remote MCP (Streamable HTTP) + OAuth 2.1**
  - Zero-dependency JSON-RPC 2.0 client supporting `application/json` and `text/event-stream` (SSE) with `Mcp-Session-Id` tracking.
  - **OAuth 2.1 + mandatory PKCE (`S256`)** with RFC 9728 Protected Resource discovery, RFC 8414 / OIDC Authorization Server discovery, Dynamic Client Registration (RFC 7591), CSRF `state` verification, RFC 9207 `iss` checks, and automatic `refresh_token` rotation.
  - Strict tool namespacing (`mcp__<server_id>__<tool_name>`).
  - Fail-closed **MCP Permission Dialog**: *Yes* (allow once), *Yes and always (low)* (persisted allowlist managed in Setup), or *No and tell me what to do* (inline guidance sent back to the model).

## Security Model

- **Encrypted secrets at rest**: MCP bearer tokens, OAuth access/refresh tokens, and metadata are encrypted with **Android Keystore (`AES/GCM/NoPadding`)**.
- **No cloud backups**: `android:allowBackup="false"`.
- **HTTPS enforced**: Remote AI and MCP endpoints must use `https://` (`http://` is permitted only for `localhost`, `127.0.0.1`, or `::1`). Embedded URL credentials (`user:pass@host`) are rejected.
- **Disabled by default**: Newly added MCP servers stay `enabled = false` until explicitly enabled.
- **Fail-closed approval**: Unhandled or timed-out MCP tool requests are automatically denied.
- **Hardened automation**: `shizuku_shell` stays disabled.

## Requirements

- **Android 8.0 (API 26) or newer** (tested on Infinix Note 50 Pro, Android 16 / XOS)
- Android Studio / Gradle (with JDK matching the project toolchain)
- Rust toolchain + Android NDK targets for building `rust_core`
- Optional: [Shizuku](https://shizuku.rikka.app/) for elevated Android capabilities

## Setup on Device

1. Install the APK and open **Jarvis on Mobile**.
2. Open the **Setup** tab:
   - **Silent Wake Listener**: Grant Microphone + Notification permissions, set your wake word (e.g. `jarvis`), and tap **Start Silent Listener**.
   - **HUD Overlay & Voice**: Optionally grant *Display over other apps* and toggle **Jarvis Voice Reply (TTS)**.
   - **AI Brain**: Enter your OpenAI-compatible endpoint URL, model name, and API key (optional for `localhost`).
   - **System & Permissions**: Download the offline voice model (~200 MB) and configure Accessibility / Shizuku / Battery optimization as needed.
   - **Remote MCP Servers**: Add an HTTPS MCP endpoint (saved disabled by default). Tap **OAuth** to sign in via `jarvismobile://oauth/callback` or supply a Bearer token, then tap **Enable**.

## Architecture Overview

| Component | Responsibility |
| --- | --- |
| `MainActivity.kt` | Chat v2, Setup v2, OAuth redirect handling (`singleTop`), capability checks, MCP management UI |
| `HudV2Views.kt` / `HudDrawables.kt` | Custom Canvas/Drawable Stark-HUD backdrop, reactor frames, tabs, composer, and buttons |
| `JarvisOrbView.kt` | Audio-reactive arc-reactor centerpiece and listening orb |
| `JarvisAgent.kt` | OpenAI-compatible chat completions loop and tool dispatch |
| `McpStore.kt` | Keystore AES-GCM storage for MCP servers, tokens, OAuth metadata, and always-allowed tools |
| `McpClient.kt` | Zero-dependency Streamable HTTP JSON-RPC 2.0 + SSE client |
| `McpOAuthManager.kt` | OAuth 2.1 + PKCE (`S256`) discovery, DCR, callback validation, and token refresh |
| `McpApprovalManager.kt` / `McpApprovalDialog.kt` | Fail-closed approval bridge and Stark-HUD permission dialog |
| `McpManager.kt` | Tool discovery, namespacing, allowlist checks, and execution |

## Build & Documentation

- Remote MCP overview: [`docs/MCP.md`](docs/MCP.md)
- Release checklist: [`docs/RELEASE_CHECKLIST.md`](docs/RELEASE_CHECKLIST.md)

Build via Gradle:

```bash
./gradlew assembleDebug
```

> Release builds should be signed with your own keystore stored outside git. Never commit signing keys, API keys, or OAuth tokens.

## Status

Active pre-release preparation — see [`docs/RELEASE_CHECKLIST.md`](docs/RELEASE_CHECKLIST.md) for remaining verification steps before `v1.0.0`.
