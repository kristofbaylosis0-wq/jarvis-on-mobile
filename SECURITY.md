# Security Policy

## Supported versions

Security fixes are currently targeted at the latest development version. Pre-release builds may contain known issues and should not be used with sensitive accounts or data.

## Reporting a vulnerability

Please do not publish exploitable vulnerabilities in public issues. Use GitHub's private vulnerability reporting feature if it is enabled for this repository. Include the affected version, impact, and reproducible steps. Never include API keys, personal data, or screenshots containing private information.

## Security model and permissions

Jarvis can use Android Accessibility, microphone, overlay, and optional Shizuku capabilities. These permissions are powerful:

- Accessibility can inspect and interact with content in other apps.
- Screen-reading and screenshot data may be sent to the AI provider configured by the user.
- Microphone audio is processed locally for wake-word detection and transcription in the current design; verify behavior for the exact build you install.
- Shizuku grants elevated shell capabilities. Only grant it to a build you trust.

Never paste API keys into issues, pull requests, logs, or screenshots. Use a provider key dedicated to Jarvis and revoke it if exposed.

## Safe use

Treat text displayed by other apps, websites, notifications, and documents as untrusted input. Review actions before allowing an assistant to send messages, delete data, make purchases, change security settings, or execute commands.

Do not install APKs from untrusted sources. Prefer building from source or using releases published by the repository maintainer.
