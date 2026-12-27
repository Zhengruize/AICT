# AICT · AI Chat Terminal (Linux Desktop)

**English | [中文](README.md)**

**📖 Full feature reference & implementation details: [docs/TECHNICAL.md](docs/TECHNICAL.md) (Chinese)**

> **A local-first, extensible AI chat terminal for Linux with a real plugin platform, context management, and multi-protocol API access.**
> Bring your own API key and connect directly to OpenAI Chat / Responses / Anthropic-compatible endpoints, with multimodal input, tool-calling workflows and programmable plugins.

[![Release](https://img.shields.io/github/v/release/Zhengruize/AICT?style=flat-square&label=release)](https://github.com/Zhengruize/AICT/releases/latest)
[![License](https://img.shields.io/github/license/Zhengruize/AICT?style=flat-square)](LICENSE)
![Platform](https://img.shields.io/badge/Linux-GTK4%20%2F%20libadwaita-3FAEE8?style=flat-square&logo=linux&logoColor=white)
![Format](https://img.shields.io/badge/package-.deb%20%2F%20tar.gz-A81D33?style=flat-square&logo=debian&logoColor=white)

**[⬇️ Download .deb](https://github.com/Zhengruize/AICT/releases/download/v6.0.0-linux/aict_6.0.0_amd64.deb)** · **[Download portable tar.gz](https://github.com/Zhengruize/AICT/releases/download/v6.0.0-linux/aict-linux-6.0.0.tar.gz)** · Latest: **v6.0.0-linux**

> `.deb` SHA-256: `b581eb2235017c071396526ce5e61b1cc5ddf14974afad4883eccce325d00953`  
> `tar.gz` SHA-256: `8dfcf9f93cac52d29041549b800816af929a3bebf063c89866aa9969e45cb4b3`  
> Checksums: [SHA256SUMS](https://github.com/Zhengruize/AICT/releases/download/v6.0.0-linux/SHA256SUMS) · Release notes: [v6.0.0-linux](https://github.com/Zhengruize/AICT/releases/tag/v6.0.0-linux)

> This branch (`AICT_Linux`) focuses on the **Linux desktop app (GTK4 + libadwaita + WebKitGTK)**. The Android app continues on the `main` branch; Android sources (`app/`, ...) are kept here only for reference. Linux build/development lives in [`linux/`](linux/).

## Install & Run

### Requirements

- x86_64 Linux desktop (released package is `amd64`; arm64 can be built from source)
- GTK 4.10+, libadwaita 1.4+, WebKitGTK 6.0 (`libgtk-4-1`, `libadwaita-1-0`, `libwebkitgtk-6.0-4` on Debian/Ubuntu)
- Optional: `libsecret-tools` for the system keyring (`secret-tool`); without it AICT falls back to a master-password encrypted file (or `AICT_MASTER_PASSWORD`)
- The packages bundle a jlink Java runtime — no system Java required

> In containers without user namespaces, WebKitGTK may fail to start; set `WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS=1` in that case (not needed on normal desktops).

### Option 1: .deb (recommended)

```bash
sudo apt install ./aict_6.0.0_amd64.deb
aict
```

### Option 2: portable tar.gz

```bash
tar -xzf aict-linux-6.0.0.tar.gz
./aict-linux-6.0.0/bin/aict
```

## Highlights

- **Local & private** — sessions and attachments stay in XDG directories (`~/.local/share/aict`, `~/.config/aict`); API keys live in the system keyring (`secret-tool`) or a PBKDF2 + AES-256-GCM encrypted file protected by a master password; no accounts, no telemetry, no cloud sync.
- **Bring your own endpoint** — native OpenAI Chat Completions, OpenAI Responses and Anthropic Messages protocols; any OpenAI/Anthropic-compatible relay, OpenRouter, Ollama, etc.; arbitrary model parameters via form or raw JSON.
- **Multimodal** — images, PDF, WAV/MP3 audio, MP4 video (where the selected protocol and model support them).
- **Agent-style tools** — `websearch`, `draw-svg`, `draw-chart`, `draw-flow`, `view-assets`, `run_js` calculator with `aict` SDK, `ask_user`, `recall_context`, plus a `draft → add_assets → reply` drafting workflow with collapsible process cards.
- **Real context management** — per-model token budget, staged slimming, rolling summaries, hard-limit trimming/blocking, a diagnostics & manual compaction panel.
- **Plugin platform** — JS sandbox (persistent scope, per-plugin serial queue, timeouts), permission matrix with per-feature switches, hooks, inter-plugin IPC (event bus + point-to-point calls), custom protocol adapters, HTML panels (WebKitGTK + `AictPanel` bridge), provider presets, themes and actions. Linux supports **JS plugins only**; DEX plugins are rejected explicitly.
- **Native desktop UI** — GTK4 + libadwaita split view and navigation stack, light/dark/system theme with custom accent color, offline Markdown + KaTeX rendering in WebKitGTK, native file dialogs, clipboard and external links.

## Quick start

1. Install the `.deb` above or extract the tar.gz and run `aict`.
2. Open **Providers** on the left, add a provider from a preset (Agnes CN / DeepSeek) and enter your API key, or add any OpenAI Chat / Responses / Anthropic-compatible endpoint.
3. Open **Chats** → new conversation. Use the composer buttons for attachments and recording, and the tool settings dialog to switch search mode, enabled tools and tool-call mode per session.

## Documentation

| Doc | Content |
|---|---|
| [Technical reference (Chinese)](docs/TECHNICAL.md) | Linux architecture, features, protocols, tools, plugins, context engine, known limitations |
| [Linux port plan (Chinese)](docs/LINUX_PORT_PLAN.md) | Modules, platform decisions, packaging and verification status |
| [FAQ (Chinese)](docs/FAQ.md) | Install, dependencies, keyring/master password, tools, context, plugin safety |
| [Plugin development (Chinese)](docs/PLUGINS.md) | Manifest, JS API, hooks, HTML panels, custom protocols (JS only on Linux) |
| [Development & testing (Chinese)](docs/DEVELOPMENT.md) | Project layout, system dependencies, build/test/package/smoke commands |
| [Changelog](CHANGELOG.md) · [Roadmap](docs/ROADMAP.md) | Release history and what's next |

## Security & privacy

Everything is stored locally. API keys are stored in `secret-tool` when available, otherwise encrypted with a master-password-derived key (PBKDF2-HMAC-SHA256 + AES-256-GCM, mode 0600). Cleartext HTTP is allowed for local/LAN endpoints such as Ollama; use HTTPS for public endpoints. Plugin HTML panels are served from a random localhost port with a random token and a strict CSP; outbound network access must go through `AictPanel.call` → plugin handler → `ctx.http` allow-list. The `java` permission is equivalent to arbitrary code execution inside the app — **only install plugins you trust**.

## Build from source

```bash
# Requires JDK 22+ (GTK module targets Java 22; verified with JDK 25)
./gradlew -p linux test                    # 115 unit tests
./gradlew -p linux :app-gtk:installDist
./linux/app-gtk/build/install/app-gtk/bin/app-gtk
./gradlew -p linux :app-gtk:packageLinux   # builds tar.gz + .deb
```

## License

[Apache License 2.0](LICENSE). Issues and feedback are welcome.
