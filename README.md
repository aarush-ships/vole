<p align="center">
  <img src="assets/vole-wordmark.svg" alt="Vole — Pocket AI Agent Team for Android + Termux" width="480" />
</p>

<p align="center">
  <strong>Standalone, local-first multi-agent AI assistant built natively for Android + Termux (v0.3.1).</strong><br/>
  3-layer phone control · One-Heavy-Request optimizer · Multi-window UI automation · Zero-token Key Vault
</p>

<p align="center">
  <a href="https://github.com/aarush-ships/vole/releases/latest"><strong>Download Latest APK (v0.3.1)</strong></a>
  &nbsp;·&nbsp;
  <a href="https://aarush-ships.github.io/vole/"><strong>Live Site &amp; Preview</strong></a>
  &nbsp;·&nbsp;
  <a href="#quick-start">Quick Start</a>
  &nbsp;·&nbsp;
  <a href="LICENSE">Apache-2.0</a>
</p>

<p align="center">
  <a href="https://github.com/aarush-ships/vole/actions/workflows/android-build.yml"><img src="https://github.com/aarush-ships/vole/actions/workflows/android-build.yml/badge.svg" alt="Vole CI"></a>
  <a href="https://github.com/aarush-ships/vole/releases/latest"><img src="https://img.shields.io/github/v/release/aarush-ships/vole?label=release&amp;color=3e5243" alt="Latest Release"></a>
  <a href="https://github.com/aarush-ships/vole/blob/main/LICENSE"><img src="https://img.shields.io/github/license/aarush-ships/vole?color=52524c" alt="Apache-2.0 License"></a>
  <a href="https://aarush-ships.github.io/vole/"><img src="https://img.shields.io/badge/site-github.io-bf4329" alt="GitHub Pages Site"></a>
</p>

## Why Vole?

Desktop agent apps treat your phone as a remote control for a laptop. **Vole** (`com.aarush.vole`) runs the entire multi-agent roster natively on your Android phone using Kotlin, Jetpack Compose, Room v3 (`@Fts4` memory + persistent `pending_continuations`), and a zero-dependency Python 3.11 Termux bridge.

### Highlights (v0.3.0 / v0.3.1)

- **Multi-Step Agent Loop & Continuation (`AgentLoopRunner`):** `onApprove` persists and resumes remaining queued steps and automatically triggers pass 2+ via Room `pending_continuations`. Time-boxed Turbo sessions (up to 6 passes, immediately revocable via HUD `STOP` or Kill Switch) allow read-only `snapshot` while keeping un-bypassable confirmation gates on `Send`, `Pay`, `Delete`, `Uninstall`, and UPI/banking apps. Includes a canonical SHA-256 screen-hash stall detector (`LoopGuard`).
- **Multi-Window UI Control (`UiTreeAnalyzer` & `VoleAccessibilityService`):** Excludes overlay, IME, and system windows; tracks keyboard occlusion; prunes layout wrappers up to 120 semantic nodes; uses event-driven settling (`250ms` debounce, `1800ms` cap); resolves targets by `#idx` → `viewId` suffix → exact text/desc → partial match with `dispatchGesture()` fallback; injects text via a 3-tier ladder (`ACTION_SET_TEXT`, API 33+ `AccessibilityInputConnection.commitText`, `EXTRA_IS_SENSITIVE` clipboard paste + immediate clear) with mandatory `refresh()` read-back verification.
- **Floating Cross-App HUD & Vision:** Draggable `TYPE_ACCESSIBILITY_OVERLAY` status pill (`AgentOverlayHud`) with a ≥48dp `STOP` button and 350ms radial tap-ripple overlay, excluded from Vole's own UI snapshots. Adds `lookup_contact{query}` (with runtime `READ_CONTACTS` request) and real API 30+ `AccessibilityService.takeScreenshot()` resized ≤1080px with an optional Set-of-Mark grid (`click_at` disabled without a screenshot in that turn).
- **Universal Model Switcher (`UniversalModelPicker`):** Reusable searchable Material 3 `ModalBottomSheet` used across Bot Studio and the Chat top bar subtitle with `All | Ready (Key Set) | Free` filters, live verification badges (`Verified · 142ms` / `Missing Key` with Vault shortcut), and inline custom model ID entry. Mid-chat switches persist directly to Room.
- **Hardened Key Vault & Preview Importer (`EnvImportParser`, `ProviderKeyValidator`):** SAF wildcard (`*/*`) `.env` / `.env.local` / `.txt` importer decoding UTF-8 and UTF-16 LE/BE BOMs (rejecting binary NUL / >64KB files), parsing `KEY=value`, `KEY: value`, `export `, unquoted inline `#` comments, and `Bearer ` prefixes with a **Preview-Before-Overwrite** bottom sheet (`NEW` / `OVERWRITE` / `UNCHANGED` masked diffs). Zero-token `GET /models` key verification with 5s timeout, `WindowManager.LayoutParams.FLAG_SECURE` while viewing the Vault, `android:allowBackup="false"`, and zero plaintext fallback.
- **OxygenOS 16 & Anti-Slop Polish:** Bundled Bricolage Grotesque, IBM Plex Sans, and IBM Plex Mono typography, WCAG AA ≥4.5:1 tokens (including dark Kill Switch `#11100F` on `#F25C54` and light Turbo banner `#A93820` on `#F1EDE6`), decluttered 3-control chat header with `⋮` overflow, collapsible tool-call timeline chips, and a compact **OxygenOS 16 Health Card** checking Accessibility, Doze whitelist, and `specialUse` Foreground Service.
- **One-Heavy-Request Engine + Hardened Termux Bridge:** Structured JSON bundles (`steps: [...]`, enforcing at most 1 mutating UI step per turn), `response_format: json_object` with HTTP 400 retry, native `tools` / `functionDeclarations` with fallback, and loopback-only (`127.0.0.1`) HMAC-SHA256 Termux bridge with strict flag parity (`rg -z/--search-zip`, `curl -K/--config/-T/--upload-file`).

## UI Preview

Real Jetpack Compose screenshots rendered headlessly via Roborazzi (`780×1688`, `390×844dp @ xhdpi`):

| Bot Roster & Quota HUD | Chat, Timeline Chips & Approval | Phone Control & OxygenOS 16 Health |
| :---: | :---: | :---: |
| ![Roster](docs/screenshots/01-roster.png) | ![Chat](docs/screenshots/02-chat-approval.png) | ![Control](docs/screenshots/03-phone-control.png) |

| Key Vault & Preview Import | Dark Mode Universal Model Picker | Bot Studio & Model Field |
| :---: | :---: | :---: |
| ![Vault](docs/screenshots/04-vault-import.png) | ![Model Picker](docs/screenshots/05-model-picker.png) | ![Bot Studio](docs/screenshots/06-bot-studio.png) |

## Quick Start

### 1. Download & Install APK (Android 8.0+)
Download **[`Vole-v0.3.1-debug.apk`](https://github.com/aarush-ships/vole/releases/download/v0.3.1/Vole-v0.3.1-debug.apk)** (`18.8 MB`) and its **[SHA-256 checksum](https://github.com/aarush-ships/vole/releases/download/v0.3.1/Vole-v0.3.1-debug.apk.sha256)** — or browse **[all releases](https://github.com/aarush-ships/vole/releases/latest)**.

> **OnePlus / OxygenOS 15–16 Note (Restricted Settings):** Android may gray out **Accessibility → Vole Phone Control** for directly sideloaded APKs. Either tap **⋮ → Allow restricted settings** inside Vole's App Info page, or install via **[SAI (Split APKs Installer)](https://github.com/Aefyr/SAI)** / `adb install` so Accessibility unlocks cleanly.

### 2. Start the Termux Bridge (on your Android phone)
```bash
cd termux-bridge
bash setup_bridge.sh
```
Copy the generated 256-bit HMAC secret from `~/.vole/.vole_secret` into **Vole → Vault & Quota**.

### 3. Build, Test & Verify on Device
```bash
# Run Termux bridge unit + Red-Team adversarial security tests (25 tests)
python3 -m unittest discover -s termux-bridge/tests -v

# Run Android Kotlin/Robolectric/Roborazzi tests (57 tests) & assemble debug APK
./gradlew testDebugUnitTest assembleDebug --no-daemon

# Optional OnePlus Nord 4 ADB smoke verification (Accessibility, Doze, phantom procs, WhatsApp nonce)
./scripts/verify_nord4.sh
```

## Security & Red-Team Posture

- Loopback-only (`127.0.0.1`) bridge binding with `X-Vole-Timestamp`, `X-Vole-Nonce`, and `X-Vole-Signature` (HMAC-SHA256 over canonical method/path/timestamp/nonce/body-SHA256).
- Zero `shell=True` calls; shell metacharacters, relative symlink escapes, decimal/hex/IPv6-mapped SSRF, `file://` schemes, HTTP `-L` redirects, `rg -z/--search-zip`, and `curl -K/--config/-T/--upload-file` are blocked identically in Kotlin `ToolRegistry` and `termux-bridge/policy.py`.
- Word-boundary `sensitiveUiKeywords` checks run only on tap target labels/IDs (never on free-form message bodies in `type.text`).
- Untrusted screen/tool output is fenced inside `<UNTRUSTED_SCREEN_OR_TOOL_OUTPUT>` tags with closing-tag redaction.
- API keys are sent only in request headers (`x-goog-api-key`, `Authorization: Bearer`), masked in import previews, hidden from screenshots/Recents via `FLAG_SECURE`, and stored exclusively in Android Keystore `EncryptedSharedPreferences`.

## License

Apache License 2.0 — see [LICENSE](LICENSE).
