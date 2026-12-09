package com.aarush.vole.tools

import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.engine.PlannedStep

enum class ToolRisk { SAFE, CONFIRM, BLOCKED }

data class RiskAssessment(val risk: ToolRisk, val reason: String)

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
        "termux-brightness", "termux-clipboard-get", "termux-notification-list"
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
            PermissionMode.TURBO -> if (base.risk == ToolRisk.CONFIRM) {
                RiskAssessment(ToolRisk.SAFE, "Turbo Mode: pre-approved (${base.reason})")
            } else {
                base
            }
        }
    }

    private fun classifyIntent(step: PlannedStep): RiskAssessment = when (step.tool.lowercase()) {
        "open_app", "open_settings", "clipboard_get", "workspace_read" -> RiskAssessment(ToolRisk.SAFE, "Non-destructive Android intent.")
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
        if (rawBin in safeTermuxBins) {
            if (args.any { it.startsWith("/") || it.contains("..") || it.startsWith("~") }) {
                return RiskAssessment(ToolRisk.BLOCKED, "Read-only command cannot target paths outside workspace.")
            }
            return RiskAssessment(ToolRisk.SAFE, "Read-only Termux command.")
        }
        return RiskAssessment(ToolRisk.CONFIRM, "Termux command '$rawBin' requires approval.")
    }

    private fun classifyAccessibility(step: PlannedStep): RiskAssessment = when (step.tool.lowercase()) {
        "snapshot", "screenshot", "wait", "scroll", "back", "home", "recents" ->
            RiskAssessment(ToolRisk.SAFE, "Non-destructive UI navigation/inspection.")
        "tap", "type" -> {
            val label = (step.args["label"].orEmpty() + " " + step.args["text"].orEmpty()).lowercase()
            val hit = sensitiveUiKeywords.firstOrNull { label.contains(it) }
            if (hit != null) {
                RiskAssessment(ToolRisk.CONFIRM, "Sensitive UI target matched '$hit' — explicit approval required.")
            } else {
                RiskAssessment(ToolRisk.CONFIRM, "On-screen UI mutation requires approval.")
            }
        }
        else -> RiskAssessment(ToolRisk.BLOCKED, "Unsupported accessibility action: ${step.tool}")
    }
}
