# Contributing

Thanks for considering a contribution to Jarvis on Mobile.

## Before opening a pull request

- Explain the problem and intended behavior.
- Keep changes focused and preserve the Kotlin/Rust architecture unless a redesign is justified.
- Never commit API keys, signing keys, personal data, private screenshots, model binaries, or local build output.
- For microphone, Accessibility, Shizuku, networking, or credential changes, explain permission and privacy implications.
- Test the Android build and include device/Android-version details where relevant.

## Validation

Run `cargo test` in `rust_core` and build the Android debug APK using the README steps. If a test cannot be run, state that clearly in the pull request.
