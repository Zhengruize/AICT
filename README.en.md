# AICT · AI Chat Terminal

**English | [中文](README.md)**

**📖 Full feature reference & implementation details: [docs/TECHNICAL.md](docs/TECHNICAL.md) (Chinese)**

> **An open-source, local-first AI chat terminal for Android with a real plugin platform, context management, and multi-protocol API access.**
> Bring your own API key and connect directly to OpenAI Chat / Responses / Anthropic-compatible endpoints, with multimodal input, tool-calling workflows and programmable plugins.

[![Release](https://img.shields.io/github/v/release/Zhengruize/AICT?style=flat-square&label=release)](https://github.com/Zhengruize/AICT/releases/latest)
[![License](https://img.shields.io/github/license/Zhengruize/AICT?style=flat-square)](LICENSE)
![Platform](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)

**[⬇️ Download latest APK](https://github.com/Zhengruize/AICT/releases/latest)** · Latest: **v5.1.0** · Android 8.0+ · Kotlin + Jetpack Compose + Material 3

> Current APK: [AI-Chat-Terminal-v5.1.0.apk](https://github.com/Zhengruize/AICT/releases/download/v5.1.0/AI-Chat-Terminal-v5.1.0.apk) · SHA-256 `c5378d8cc29b76f5d645998ae315edaab83a76c8dbc19a5ac1695b05f00841c7`

## Highlights

- **Local & private** — sessions and attachments stay on device; API keys are encrypted with an Android Keystore AES-256-GCM key; no accounts, no telemetry, no cloud sync.
- **Bring your own endpoint** — native OpenAI Chat Completions, OpenAI Responses and Anthropic Messages protocols; any OpenAI/Anthropic-compatible relay, OpenRouter, Ollama, etc.; arbitrary model parameters via form or raw JSON.
- **Multimodal** — images, PDF, WAV/MP3 audio, MP4 video (where the selected protocol and model support them).
- **Agent-style tools** — `websearch`, `draw-svg`, `draw-chart`, `draw-flow`, `view-assets`, `run_js` calculator with `aict` SDK, `ask_user`, `recall_context`, plus a `draft → add_assets → reply` drafting workflow with collapsible "work process" cards.
- **Real context management** — per-model token budget, staged slimming, rolling summaries, hard-limit trimming/blocking, a diagnostics & manual compaction panel, and `recall_context` to search older raw history.
- **Plugin platform** — JS sandbox (persistent scope, per-plugin serial queue, timeouts), experimental DEX plugins, 14 permissions with per-feature switches, hooks (`beforeRequest` / `beforeTool` / `afterTool` / `generateTitle` / `onContextBuild` / `onError`), custom protocol adapters, HTML panels, provider presets, themes and actions.
- **Native UI** — Jetpack Compose Material 3, dynamic color, Markdown + GFM tables + LaTeX math, streaming reasoning, token usage, branches, session search, multi-select and JSON export/import.

## Who is it for?

For people who already have an API key (or a self-hosted/relay endpoint), care about local data and request transparency, and want to tinker with tools, prompts, context policies or plugins.

It is **not** a ready-to-use SaaS with bundled credits/accounts, and it is Android-only.

## Quick start

1. Download the APK from [Releases](https://github.com/Zhengruize/AICT/releases/latest) and install it (Android 8.0+).
2. Open **Providers** and select a preset (Agnes CN / DeepSeek) to enter your API key, or add any OpenAI Chat / Responses / Anthropic-compatible endpoint.
3. Open **Chats** → new conversation. Use `+` for attachments; the chips above the input switch search mode, enabled tools and tool-call mode per session.

## Documentation

| Doc | Content |
|---|---|
| [Technical reference (Chinese)](docs/TECHNICAL.md) | Complete feature list, protocols, tools, plugins, context mechanism, known limitations |
| [FAQ (Chinese)](docs/FAQ.md) | API keys, tool calling, context limits, plugin safety |
| [Plugin development (Chinese)](docs/PLUGINS.md) | Manifest, JS/DEX API, hooks, panels, protocols |
| [Changelog](CHANGELOG.md) · [Roadmap](docs/ROADMAP.md) | Release history and what's next |
| [AI Forge plugin](https://github.com/Zhengruize/AICT-Forge-Plugin) | A separate plugin that lets the model build & install AICT plugins inside the app |

## Security & privacy

Everything is stored locally in the app's private directory. API keys are encrypted at rest with a Keystore-backed AES-256-GCM key (`allowBackup=false`). Cleartext HTTP is allowed for local/LAN endpoints such as Ollama; use HTTPS for public endpoints. Plugins must declare permissions; the `java` permission is equivalent to arbitrary code execution inside the app — **only install plugins you trust** and verify the SHA-256 displayed during installation.

## License

[Apache License 2.0](LICENSE). Issues and feedback are welcome.
