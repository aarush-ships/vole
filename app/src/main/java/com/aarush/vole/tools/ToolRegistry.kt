package com.aarush.vole.tools

import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.engine.PlannedStep

enum class ToolRisk { SAFE, CONFIRM, BLOCKED }

/**
 * [alwaysConfirm] marks actions that need a human every time, even in Turbo mode:
 * reads that can expose private data to the model provider (screen contents,
 * clipboard, notifications), sensitive UI targets, arbitrary code execution,
 * network transfers, and messaging, calls, contacts, location, camera or microphone.
 */
data class RiskAssessment(val risk: ToolRisk, val reason: String, val alwaysConfirm: Boolean = false)

object RiskClassifier {
    private val sensitiveUiKeywords = setOf(
        "pay", "send", "transfer", "confirm", "buy", "purchase",
        "delete", "remove", "uninstall", "format", "reset", "grant",
        "allow", "authorize", "upi", "otp", "password", "pin"
    )

    private val shellMetaRegex = Regex("[;&|`\$><\n\r\u0000\u0085\u2028\u2029]")
    private val sensitivePathFragments = listOf(
        ".ssh", ".gnupg", ".vole_secret", "bridge_token",
        "/proc/", "/sys/", "/etc/shadow", "/data/data/"
    )
    private val hardBlockedBins = setOf(
        "su", "sudo", "tsu", "doas", "rm", "dd", "mkfs", "fdisk",
        "chmod", "chown", "mount", "umount", "reboot", "shutdown",
        "iptables", "nc", "ncat", "netcat", "socat", "ssh", "scp",
        "telnet", "passwd", "killall", "ln"
    )
    private val safeTermuxBins = setOf(
        "ls", "pwd", "whoami", "uname", "date", "uptime", "df", "free",
        "cat", "head", "tail", "wc", "stat", "file", "du", "which",
        "grep", "rg", "find", "tree", "jq", "ps", "id",
        "termux-battery-status", "termux-wifi-connectioninfo", "termux-volume",
        "termux-brightness"
    )
    /** Read-only, but may return OTPs, messages or banking data. */
    private val sensitiveReadTermuxBins = setOf("termux-clipboard-get", "termux-notification-list")
    /** Run arbitrary code, move data over the network, or reach people and sensors. */
    private val alwaysConfirmTermuxBins = setOf(
        "python", "python3", "node", "npm", "npx", "pip", "pip3", "sqlite3",
        "curl", "wget", "git", "claude", "codex", "crush", "opencode", "grok",
        "termux-sms-send", "termux-sms-list", "termux-contact-list", "termux-call-log",
        "termux-location", "termux-camera-photo", "termux-microphone-record",
        "termux-telephony-call", "termux-share", "termux-open-url"
    )
    private val blockedFindFlags = setOf(
        "-exec", "-execdir", "-delete", "-ok", "-okdir",
        "-fprint", "-fprintf", "-fprint0", "-fls", "-L", "-H", "-follow"
    )

    fun classify(
        step: PlannedStep,
        mode: PermissionMode,
        allowIntents: Boolean = true,
        allowTermux: Boolean = true,
        allowAccessibility: Boolean = true
    ): RiskAssessment {
        when (step.layer.lowercase()) {
            "intent" -> if (!allowIntents) return RiskAssessment(ToolRisk.BLOCKED, "Layer 1 (Intents) is disabled for this bot.")
            "termux" -> if (!allowTermux) return RiskAssessment(ToolRisk.BLOCKED, "Layer 2 (Termux) is disabled for this bot.")
            "accessibility" -> if (!allowAccessibility) return RiskAssessment(ToolRisk.BLOCKED, "Layer 3 (Accessibility) is disabled for this bot.")
        }
        if (KillSwitchService.isKilled.get()) {
            return RiskAssessment(ToolRisk.BLOCKED, "Kill switch is active.")
        }

        val base = when (step.layer.lowercase()) {
            "intent" -> classifyIntent(step)
            "termux" -> classifyTermux(step)
            "accessibility" -> classifyAccessibility(step)
            else -> RiskAssessment(ToolRisk.BLOCKED, "Unknown layer: ${step.layer}")
        }

        if (base.risk == ToolRisk.BLOCKED) return base
        return when (mode) {
            PermissionMode.READ_ONLY -> if (base.risk == ToolRisk.SAFE) base else RiskAssessment(ToolRisk.BLOCKED, "Bot is in Read-Only mode.")
            PermissionMode.ASK_ALWAYS -> RiskAssessment(ToolRisk.CONFIRM, "Bot policy requires approval for every action.")
            PermissionMode.AUTO_SAFE -> base
            PermissionMode.TURBO -> if (base.risk == ToolRisk.CONFIRM && !base.alwaysConfirm) {
                RiskAssessment(ToolRisk.SAFE, "Turbo Mode: pre-approved (${base.reason})")
            } else {
                base
            }
        }
    }

    private fun classifyIntent(step: PlannedStep): RiskAssessment = when (step.tool.lowercase()) {
        "open_app", "open_settings", "workspace_read" -> RiskAssessment(ToolRisk.SAFE, "Non-destructive Android intent.")
        "clipboard_get" -> RiskAssessment(ToolRisk.CONFIRM, "Reading the clipboard can expose passwords or OTPs; approval required.", alwaysConfirm = true)
        "prefill_whatsapp", "prefill_sms", "prefill_email", "set_alarm", "set_dnd", "add_calendar", "clipboard_set", "workspace_write" ->
            RiskAssessment(ToolRisk.CONFIRM, "Modifies device state or drafts external message.")
        else -> RiskAssessment(ToolRisk.BLOCKED, "Unsupported intent tool: ${step.tool}")
    }

    private fun classifyTermux(step: PlannedStep): RiskAssessment = when (step.tool.lowercase()) {
        "files_list" -> RiskAssessment(ToolRisk.SAFE, "Workspace directory listing.")
        "exec", "termux_api" -> classifyTermuxCommand(step.args["command"].orEmpty())
        "batch" -> {
            val cmds = batchCommands(step)
            if (cmds.isEmpty()) {
                RiskAssessment(ToolRisk.BLOCKED, "Empty Termux batch.")
            } else {
                val each = cmds.map { classifyTermuxCommand(it) }
                each.firstOrNull { it.risk == ToolRisk.BLOCKED }
                    ?: each.firstOrNull { it.risk == ToolRisk.CONFIRM && it.alwaysConfirm }
                    ?: each.firstOrNull { it.risk == ToolRisk.CONFIRM }
                    ?: RiskAssessment(ToolRisk.SAFE, "Read-only Termux batch.")
            }
        }
        else -> RiskAssessment(ToolRisk.BLOCKED, "Unsupported Termux tool: ${step.tool}")
    }

    fun batchCommands(step: PlannedStep): List<String> =
        step.args["commands"].orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.take(12)

    private fun classifyTermuxCommand(rawCmd: String): RiskAssessment {
        val cmd = rawCmd.trim()
        if (cmd.isEmpty()) return RiskAssessment(ToolRisk.BLOCKED, "Empty Termux command.")
        if (shellMetaRegex.containsMatchIn(cmd)) {
            return RiskAssessment(ToolRisk.BLOCKED, "Shell metacharacters are blocked by Vole policy.")
        }
        val tokens = cmd.split(Regex("\\s+"))
        val rawBin = tokens.first().trim('\'', '"')
        if ('/' in rawBin || '\\' in rawBin) {
            return RiskAssessment(ToolRisk.BLOCKED, "Explicit binary paths are blocked; pass a bare binary name.")
        }
        if (rawBin in hardBlockedBins) {
            return RiskAssessment(ToolRisk.BLOCKED, "Binary '$rawBin' is permanently blocked.")
        }
        val lowerCmd = cmd.lowercase()
        if (sensitivePathFragments.any { lowerCmd.contains(it) }) {
            return RiskAssessment(ToolRisk.BLOCKED, "Command references a protected secret or system path.")
        }
        val args = tokens.drop(1)
        if (rawBin == "find" && args.any { it in blockedFindFlags }) {
            return RiskAssessment(ToolRisk.BLOCKED, "find -exec/-delete/-ok/-L is blocked.")
        }
        if (rawBin == "rg" && args.any { it == "--pre" || it.startsWith("--pre=") || it == "--pre-glob" || it.startsWith("--pre-glob=") || it == "-L" || it == "--follow" }) {
            return RiskAssessment(ToolRisk.BLOCKED, "rg --pre/--follow is blocked.")
        }
        symlinkOrWriteFlag(rawBin, args)?.let { return RiskAssessment(ToolRisk.BLOCKED, it) }
        if (rawBin in sensitiveReadTermuxBins) {
            return RiskAssessment(ToolRisk.CONFIRM, "'$rawBin' can expose OTPs or private messages; approval required.", alwaysConfirm = true)
        }
        if (rawBin in alwaysConfirmTermuxBins) {
            return RiskAssessment(ToolRisk.CONFIRM, "'$rawBin' runs code, uses the network or reaches people; approval required every time.", alwaysConfirm = true)
        }
        if (rawBin in safeTermuxBins) {
            if (args.any { it.startsWith("/") || it.contains("..") || it.startsWith("~") }) {
                return RiskAssessment(ToolRisk.BLOCKED, "Read-only command cannot target paths outside workspace.")
            }
            return RiskAssessment(ToolRisk.SAFE, "Read-only Termux command.")
        }
        return RiskAssessment(ToolRisk.CONFIRM, "Termux command '$rawBin' requires approval.")
    }

    /** True when a short-flag cluster such as -rRn contains [letter]. */
    private fun hasShortFlag(args: List<String>, letter: Char): Boolean =
        args.any { it.startsWith("-") && !it.startsWith("--") && letter in it.drop(1) }

    /** Mirrors termux-bridge/policy.py: read-only bins must not follow symlinks or write files. */
    private fun symlinkOrWriteFlag(bin: String, args: List<String>): String? = when (bin) {
        "grep" -> if (hasShortFlag(args, 'R') || args.any { it == "--dereference-recursive" }) "grep -R follows symlinks out of the workspace." else null
        "tree" -> when {
            hasShortFlag(args, 'o') || args.any { it.startsWith("--output") } -> "tree -o writes a file; read-only commands cannot write."
            hasShortFlag(args, 'l') || hasShortFlag(args, 'R') || args.any { it == "--follow" } -> "tree -l/-R follows symlinks or writes files."
            else -> null
        }
        "du", "ls" -> if (hasShortFlag(args, 'L') || args.any { it == "--dereference" }) "$bin -L follows symlinks out of the workspace." else null
        else -> null
    }

    private fun classifyAccessibility(step: PlannedStep): RiskAssessment = when (step.tool.lowercase()) {
        "snapshot", "screenshot" -> RiskAssessment(
            ToolRisk.CONFIRM,
            "Reading the screen sends its contents (possibly OTPs, messages or banking details) to the model provider; approval required.",
            alwaysConfirm = true
        )
        "wait", "scroll", "back", "home", "recents" ->
            RiskAssessment(ToolRisk.SAFE, "Non-destructive UI navigation/inspection.")
        "tap", "type" -> {
            val label = (step.args["label"].orEmpty() + " " + step.args["text"].orEmpty()).lowercase()
            val hit = sensitiveUiKeywords.firstOrNull { label.contains(it) }
            if (hit != null) {
                RiskAssessment(ToolRisk.CONFIRM, "Sensitive UI target matched '$hit' — explicit approval required.", alwaysConfirm = true)
            } else {
                RiskAssessment(ToolRisk.CONFIRM, "On-screen UI mutation requires approval.")
            }
        }
        else -> RiskAssessment(ToolRisk.BLOCKED, "Unsupported accessibility action: ${step.tool}")
    }
}
