# HUD v2 Setup Screen & Universal Android Capability Checks

Added the building blocks for the refined **HUD v2 Setup** screen (`66006.jpg`) on a standalone branch so existing IDs in `activity_main.xml` and `MainActivity.kt` are never broken:

## Files Added
- `app/src/main/java/com/voicelauncher/DeviceCapabilities.kt` — Universal **Android-only** capability detector (API 26+):
  - Distinguishes **required** (`Microphone`) vs **optional** (`Notifications`, `Display Over Other Apps`, `Accessibility Service`, `Shizuku`, `Battery Optimization`) capabilities.
  - Reports `UNAVAILABLE` gracefully when microphone hardware or Shizuku isn't present—zero OEM/XOS-specific instructions.
- `app/src/main/java/com/voicelauncher/HudEmblemView.kt` — Holographic glowing cyan `Canvas` emblems for all 4 Setup cards (`MIC`, `REACTOR_J`, `BRAIN`, `SHIELD`).
- `app/src/main/res/layout/activity_setup_hud.xml` — Complete 4-card side-by-side Setup layout with emblem column, status badges, primary/secondary action buttons, and **Android-only** footer.

## Wiring Example
Set the 4 emblem types in `MainActivity.kt`:
```kotlin
findViewById<HudEmblemView>(R.id.emblemWakeMic).emblemType = HudEmblemView.Type.MIC
findViewById<HudEmblemView>(R.id.emblemReactorJ).emblemType = HudEmblemView.Type.REACTOR_J
findViewById<HudEmblemView>(R.id.emblemBrain).emblemType = HudEmblemView.Type.BRAIN
findViewById<HudEmblemView>(R.id.emblemShield).emblemType = HudEmblemView.Type.SHIELD
```
And apply `HudPanelDrawable()` to each card (`cardWakeListener`, `cardOverlayVoice`, `cardAiBrain`, `cardSystemPerms`) and `HudButtonDrawable(...)` to the buttons.
