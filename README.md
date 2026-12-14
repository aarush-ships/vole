<p align="center">
  <img src="assets/vole-wordmark.svg" alt="Vole — Pocket AI Agent Team for Android + Termux" width="480" />
</p>

<p align="center">
  <strong>Standalone, local-first MausBot / Grok Bot alternative built natively for Android + Termux.</strong><br/>
  3-layer phone control · One-Heavy-Request free-tier optimizer for Gemini &amp; OpenRouter · Hardened HMAC Termux bridge
</p>

## Why Vole?

Desktop agent apps like OpenMausBot treat your phone as a remote control for a laptop. **Vole** (`com.aarush.vole`) runs the entire multi-agent roster natively on your Android phone using Kotlin, Jetpack Compose, Room FTS4, and a zero-dependency Python 3.11 Termux bridge.

### Key Capabilities

- **One-Heavy-Request Engine (Gemini & OpenRouter Free-Tier Optimized):** Instead of burning 8–12 tiny LLM round-trips per task against OpenRouter's **50 req/day** free ceiling, Vole instructs the model to emit a single structured JSON execution bundle (`steps: [...]`, max 10 steps) executed locally in one pass via Android Intents or Termux `/v1/batch`. Includes live RPD/RPM tracking, soft-cap warnings at 45/50, automatic overflow from OpenRouter to Gemini Free Tier, `Retry-After` backoff, separated `systemInstruction` for Gemini context caching, and local Room `@Fts4` memory retrieval.
- **3-Layer Phone Control (No Root Required):**
  1. **Layer 1 — Android Intents:** App launcher, WhatsApp/SMS/Email pre-fill, Alarms, Calendar events, Share Sheet ingestion, app-scoped workspace files, and `EXTRA_IS_SENSITIVE` clipboard masking.
  2. **Layer 2 — Hardened Termux Bridge (`127.0.0.1`):** Zero-dependency Python 3.11 daemon with HMAC-SHA256 + timestamp + 128-bit nonce replay protection, workspace path/symlink jail, SSRF blocker, `/v1/batch` runner, and `Termux:API` support.
  3. **Layer 3 — Accessibility Service ("Phone Use"):** Token-pruned UI hierarchy snapshots (capped at 60 interactive nodes), tap, type, scroll, and back/home navigation with mandatory Allow/Deny cards on sensitive UI labels (`Pay`, `Send`, `UPI`, `OTP`, `Confirm`, `Delete`) and a persistent **Kill Switch** notification.
- **Approval model:** Every action is SAFE (runs), CONFIRM (shows an Allow/Deny card) or BLOCKED. Reading the screen, the clipboard or notifications always needs approval, because that text can hold OTPs, messages or banking details and would otherwise go to the model provider. **Turbo mode** pre-approves ordinary CONFIRM steps, but only on the first pass, which is planned from your own request. It never pre-approves sensitive reads, sensitive UI targets, code execution (`python3`, `node`, …), network transfers (`curl`, `git`, …), or messaging, calls, contacts, location, camera or microphone. Once tool or screen output is fed back to the model, approvals return, because that text is untrusted and may contain prompt injection.
- **Proactive Extras:** One-command Termux installer (`termux-bridge/setup_bridge.sh`), group rooms with `@bot` routing and burst coalescing, `WorkManager` 1-request scheduled routines, and Android Keystore AES-256-GCM encrypted secret storage.

## UI Preview

| Bot Roster & Quota HUD | Heavy-Request Chat & Approval | 3-Layer Phone Control | Quota Governor & Vault |
| :---: | :---: | :---: | :---: |
| ![Roster](docs/screenshots/01-roster.png) | ![Chat](docs/screenshots/02-chat-approval.png) | ![Control](docs/screenshots/03-phone-control.png) | ![Quota](docs/screenshots/04-quota-engine.png) |

## Quick Start

### 1. Start the Termux Bridge (on your Android phone)
```bash
cd termux-bridge
bash setup_bridge.sh
```
Copy the generated 256-bit HMAC secret from `~/.vole/.vole_secret` into **Vole → Vault & Quota**.

### 2. Build & Test
```bash
# Run Termux bridge unit + Red-Team adversarial security tests (25 tests)
python3 -m unittest discover -s termux-bridge/tests -v

# Run Android Kotlin unit tests & assemble debug APK
gradle testDebugUnitTest assembleDebug
```

## Security & Red-Team Posture

- Loopback-only (`127.0.0.1`) bridge binding with `X-Vole-Timestamp`, `X-Vole-Nonce`, and `X-Vole-Signature` (HMAC-SHA256 over canonical method/path/timestamp/nonce/body-SHA256).
- Zero `shell=True` calls; shell metacharacters (`; & | \` $ > < \n`), relative symlink jail escapes, decimal/hex/IPv6-mapped SSRF, `file://` schemes, and HTTP `-L` redirects are blocked in `termux-bridge/policy.py`.
- Untrusted screen/tool output is fenced inside `<UNTRUSTED_SCREEN_OR_TOOL_OUTPUT>` tags with closing-tag redaction to resist prompt injection.
- API keys are sent in request headers (`x-goog-api-key`, `Authorization: Bearer`) and stored exclusively in Android Keystore `EncryptedSharedPreferences`.

## License

Apache 2.0 — see [LICENSE](LICENSE).
