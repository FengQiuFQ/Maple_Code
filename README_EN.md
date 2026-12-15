# Maple_Code

[简体中文](README.md) | **English**

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/banner-dark.png">
    <source media="(prefers-color-scheme: light)" srcset="assets/banner-light.png">
    <img src="assets/banner-light.png" alt="Maple_Code" width="100%">
  </picture>
</p>

![minSdk 34](https://img.shields.io/badge/minSdk-34-3DDC84?logo=android&logoColor=white)
![ABI arm64-v8a](https://img.shields.io/badge/ABI-arm64--v8a-3DDC84)
[![GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue)](LICENSE)

**Maple_Code is an AI agent that runs on your Android phone.** The agent loop runs on the device: it chats, reads and writes files, writes code and runs commands in a terminal and a Linux environment, operates the phone's interface and calls system capabilities. Models are provided by [Maple_AI](https://mapleai.dev) by default, and you can connect your own model service.

It supports ARM64 devices on Android 14 and later. The core features need no root; granting root or enabling LSPosed adds the background virtual display, deeper personal-data retrieval and system entry point enhancements.

## Features

### Agent and coding

- **Local agent runtime**: model turns, tool calls and the incremental conversation record all happen on the device, with queued follow-ups and live steering while a run is in progress, conversation branching, context compaction and recovery after a dropped connection.
- **Files and terminal**: read and write files, edit code, search and run commands; an Android shell (app identity or root) and a touch PTY console, with long-running background tasks.
- **Linux environment**: Alpine or Debian, through PRoot without root or chroot on rooted devices; install progress, logs and retry are all in the app.
- **Parallel subagents**: sub-tasks run in parallel in their own contexts, with built-in `explore`, `coder` and `plan` templates, custom templates and a per-template model.
- **Scheduled tasks**: one-off, recurring and cron schedules that run in the background and notify only when something changed; Maple_Code can create and manage them from a conversation.

### Phone operation

- **Interface control**: observes the screen, taps, long-presses, types and swipes through the accessibility service; on rooted or LSPosed devices cross-app tasks can run on a background virtual display that you can preview and take over at any time.
- **System capabilities**: calendar events, alarms and timers, notes, brightness, volume, do-not-disturb, Wi-Fi, Bluetooth, app freezing and more.
- **Personal context**: retrieves notification history, calendar, location, SMS codes, calls and contacts, photos, clipboard and more on demand, opened up in tiers by the permissions you grant.
- **System entry points**: as the default digital assistant it opens a full-screen assistant overlay on a long press of the power button; Live Updates on Android 16+; power-button routing and screen-search enhancements on supported LSPosed devices.

### Extensions

- **Web**: web search, page reading and a built-in agent browser you can take over at any time.
- **Image generation**: text-to-image and image-to-image, shown in the conversation and archived in a gallery.
- **Memory, Skills and MCP**: long-term memory in `MEMORY.md`; Skills installed from GitHub or a ZIP; Streamable HTTP, legacy SSE and local stdio MCP tools; expose phone tools through the built-in MCP server ([setup](docs/MCP.md)).
- **Characters**: create or import PNG / JSON character cards, with user personas, worldbooks and separate story memory.
- **Voice**: voice input in chat and read-aloud for answers, with recognition and speech services configured separately.
- **Data**: full backup and restore, conversations exported as Markdown; Simplified Chinese, Traditional Chinese and English, dark and light themes.

## Maple_AI

- After you sign in to your Maple_AI account in the app, Maple_Code creates an inference key, fetches the available models and writes them into the "Maple_AI" model provider — you can start a conversation as soon as sign-in completes.
- The account session and the inference key are stored separately: the session is only used for account endpoints, and inference requests go through the model provider chain.
- Signing in is optional: under "Model providers" you can add any provider that speaks the OpenAI-compatible, Anthropic or Gemini protocol with its address and API key.

Service: <https://mapleai.dev>

## Build

Requirements:

- JDK 25
- Android SDK 37.2 (`platforms;android-37.2`)
- The Gradle Wrapper in this repository

```bash
./gradlew :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. Release builds read the signing configuration from environment variables; see [.github/RELEASING.md](.github/RELEASING.md).

Before committing, at least `./gradlew :app:compileDebugKotlin` must pass; CI runs `lintDebug`, `testDebugUnitTest` and `assembleDebug`.

## Technical documentation

The technical documents are written in Chinese.

- [Device support and permission boundaries](docs/ROOTLESS_SUPPORT.md): what works without root, with root and with LSPosed, and background running
- [Technical implementation](docs/TECHNICAL.md): device tools, personal-data retrieval, browser, terminal and system integration
- [Agent runtime](docs/AGENT_RUNTIME.md): agent loop, providers, steering, file tools and recovery
- [Voice](docs/VOICE.md): speech recognition and read-aloud
- [Characters](docs/CHARACTERS.md): character card compatibility, worldbooks and separate memory
- [HyperOS system entry points](docs/HYPEROS_SYSTEM_ENTRY.md): power button and screen-search adaptation
- [Terminal native components](docs/TERMINAL_NATIVE.md): building the PTY and PRoot native components
- [UI components](docs/UI_COMPONENTS.md): components for settings and management pages

## License

Maple_Code is released under [GPL-3.0](LICENSE).

This project is built on the open-source project [Eta](https://github.com/Mangi-11/Eta) (Copyright © 2026 蛮吉 (Mangi-11), GPL-3.0); Eta's copyright notices and license are kept unchanged. The full license text is in [LICENSE](LICENSE), the copyright and license notices of third-party components are in [docs/THIRD_PARTY_NOTICES.md](docs/THIRD_PARTY_NOTICES.md), and both can be read in the app under "Open-source licenses".
