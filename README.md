# Jarvis Voice Launcher (Rust + Android)

A hands-off mobile Jarvis assistant with:
- **Rust core (`rust_core`, compiled via `cargo-ndk` + JNI):** Fuzzy app matcher, wake-word command parser, tool schemas, and system prompt builder.
- **Silent wake word (no Android mic chime):** Raw `AudioRecord` + offline **Vosk**. Change your **custom voice word live** inside the Setup tab—takes effect immediately without restarting the listener.
- **Accessibility Service:** Reads visible UI nodes on screen (`read_screen`), taps (`click_element`), types (`type_text`), scrolls, presses Back/Home.
- **Shizuku bridge:** Force-stops apps (`close_app`) and runs shell commands (`shizuku_shell`).
- **In-app AI Chat + Setup:** Works with any OpenAI-compatible API (OpenRouter, Gemini OpenAI-compat endpoint, Groq, or local Ollama in Termux). Even without an API key, local `open <app>` / `close <app>` commands work offline.

## Build the APK (GitHub Actions)
1. Open the **Actions** tab on GitHub.
2. Click the latest **Build Rust + Android APK** run.
3. Download **`jarvis-voice-launcher-debug-apk`** and install `app-debug.apk`.

## Android 16 / XOS First-Time Setup
1. Open **Jarvis** → **Setup** tab.
2. Set your **Custom Voice / Wake Word** and tap **Save Voice Word (Applies Live)**.
3. Tap **Download Offline Model (~40 MB)**.
4. Add your AI endpoint, model, and API key (optional for basic offline open/close).
5. Enable **Accessibility Service**, **Shizuku**, **Mic & Notifications**, and **Disable Battery Optimization**.
6. In XOS settings, enable **Auto-start** and **lock Jarvis in Recents** so it stays alive in the background.
