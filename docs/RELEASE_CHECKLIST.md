# Release Checklist — Jarvis on Mobile (Android)

## Merged Features
- [x] Security hardening (`android:allowBackup="false"`, HTTPS-only endpoints, `shizuku_shell` disabled, Keystore AES-GCM) — PR #2
- [x] Remote MCP Streamable HTTP client & fail-closed approval gate — PR #3 / PR #6
- [x] Exact Stark-HUD Listening overlay (`J` emblem, stepped bevel card, 41-bar equalizer) — PR #4 / PR #7
- [x] Chat v2, Setup v2 & MCP Permission dialog wired into live app — PR #8

## Pending Before Public Release
- [ ] Merge PR #9 (`feat/mcp-oauth-2-1`) after CI passes
- [ ] Generate & securely back up a release signing keystore (never commit to git)
- [ ] Run R8/ProGuard release APK smoke test (verify `McpOAuthManager`, `McpStore`, `JarvisAgent`, and Rust JNI symbols)
- [ ] End-to-end device test on Infinix Note 50 Pro (Android 16 / XOS):
  - Wake word + Whisper `base.en` voice loop
  - Listening overlay, Chat v2, Setup v2
  - Remote MCP OAuth 2.1 + PKCE (`S256`) sign-in callback (`jarvismobile://oauth/callback`) and token refresh
  - MCP Permission dialog (`Yes`, `Yes and always (low)`, `No and tell me what to do`)
