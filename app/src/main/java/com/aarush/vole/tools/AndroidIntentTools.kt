package com.aarush.vole.tools

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import java.io.File

data class ToolExecResult(val ok: Boolean, val output: String)

/**
 * Layer 1 phone control: native Android Intents and app-scoped workspace files.
 */
class AndroidIntentTools(private val ctx: Context) {
    private val workspaceDir = File(ctx.filesDir, "vole_workspace").apply { mkdirs() }

    // startActivity throws when no app handles the intent (e.g. no email client), so never let
    // a single missing app crash Vole.
    fun execute(tool: String, args: Map<String, String>): ToolExecResult = runCatching { dispatch(tool, args) }
        .getOrElse { err ->
            when (err) {
                is ActivityNotFoundException -> ToolExecResult(false, "No app on this phone can handle $tool")
                else -> ToolExecResult(false, "$tool failed: ${err.message ?: err.javaClass.simpleName}")
            }
        }

    private fun dispatch(tool: String, args: Map<String, String>): ToolExecResult = when (tool.lowercase()) {
        "open_app" -> openApp(args["package"].orEmpty())
        "prefill_whatsapp" -> prefillWhatsApp(args["phone"].orEmpty(), args["text"].orEmpty())
        "prefill_sms" -> prefillSms(args["phone"].orEmpty(), args["text"].orEmpty())
        "prefill_email" -> prefillEmail(args["to"].orEmpty(), args["subject"].orEmpty(), args["body"].orEmpty())
        "set_alarm" -> setAlarm(args["hour"]?.toIntOrNull() ?: 7, args["minute"]?.toIntOrNull() ?: 0, args["label"].orEmpty())
        "add_calendar" -> addCalendarEvent(args["title"].orEmpty(), args["description"].orEmpty())
        "clipboard_get" -> getClipboard()
        "clipboard_set" -> setClipboard(args["text"].orEmpty(), args["sensitive"] == "true")
        "workspace_write" -> writeScopedFile(args["name"].orEmpty(), args["content"].orEmpty())
        "workspace_read" -> readScopedFile(args["name"].orEmpty())
        else -> ToolExecResult(false, "Unknown intent tool: $tool")
    }

    private fun openApp(pkg: String): ToolExecResult {
        if (pkg.isBlank()) return ToolExecResult(false, "Missing package name")
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
            ?: return ToolExecResult(false, "App not installed: $pkg")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(launch)
        return ToolExecResult(true, "Launched $pkg")
    }

    private fun prefillWhatsApp(phone: String, text: String): ToolExecResult {
        val digits = phone.filter { it.isDigit() }
        val uri = Uri.parse("https://wa.me/$digits?text=${Uri.encode(text)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Opened WhatsApp compose for $digits")
    }

    private fun prefillSms(phone: String, text: String): ToolExecResult {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phone)}"))
            .putExtra("sms_body", text)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Opened SMS draft for $phone")
    }

    private fun prefillEmail(to: String, subject: String, body: String): ToolExecResult {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(to)}"))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Opened email composer for $to")
    }

    private fun setAlarm(hour: Int, minute: Int, label: String): ToolExecResult {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            .putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            .putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "Vole Reminder" })
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Scheduled alarm for %02d:%02d".format(hour.coerceIn(0, 23), minute.coerceIn(0, 59)))
    }

    private fun addCalendarEvent(title: String, desc: String): ToolExecResult {
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title.ifBlank { "Vole Event" })
            .putExtra(CalendarContract.Events.DESCRIPTION, desc)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Opened calendar event draft: $title")
    }

    private fun setClipboard(text: String, sensitive: Boolean): ToolExecResult {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("vole", text)
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        return ToolExecResult(true, "Copied ${text.length} chars to clipboard")
    }

    private fun getClipboard(): ToolExecResult {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
            ?: return ToolExecResult(false, "Clipboard is empty or not readable right now")
        return ToolExecResult(true, text.take(4_000))
    }

    private fun resolveSafeFile(name: String): File? {
        if (name.isBlank() || name.contains("..") || name.startsWith("/")) return null
        val target = File(workspaceDir, name).canonicalFile
        val root = workspaceDir.canonicalFile
        // Compare whole path segments so "vole_workspace2" doesn't pass as inside "vole_workspace".
        return if (target.path.startsWith(root.path + File.separator)) target else null
    }

    private fun writeScopedFile(name: String, content: String): ToolExecResult {
        val f = resolveSafeFile(name) ?: return ToolExecResult(false, "Invalid workspace path: $name")
        f.parentFile?.mkdirs()
        f.writeText(content)
        return ToolExecResult(true, "Wrote ${content.length} chars to ${f.name}")
    }

    private fun readScopedFile(name: String): ToolExecResult {
        val f = resolveSafeFile(name) ?: return ToolExecResult(false, "Invalid workspace path: $name")
        if (!f.exists()) return ToolExecResult(false, "File not found: $name")
        return ToolExecResult(true, f.readText().take(8_000))
    }
}
