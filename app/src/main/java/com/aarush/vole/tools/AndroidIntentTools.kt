package com.aarush.vole.tools

import android.app.NotificationManager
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
import android.provider.Settings
import java.io.File

data class ToolExecResult(
    val ok: Boolean,
    val output: String,
    val imageBase64: String? = null,
    val imageMimeType: String? = null
)

/**
 * Layer 1 phone control: native Android Intents and app-scoped workspace files.
 */
class AndroidIntentTools(private val ctx: Context) {
    private val workspaceDir = File(ctx.filesDir, "vole_workspace").apply { mkdirs() }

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
        "set_dnd" -> setDoNotDisturb(args["mode"].orEmpty())
        "open_settings" -> openSettingsPanel(args["panel"].orEmpty())
        "lookup_contact" -> lookupContact(args["query"].orEmpty())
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
        if (digits.isEmpty()) return ToolExecResult(false, "Missing phone number digits")
        val uri = Uri.parse("https://wa.me/$digits?text=${Uri.encode(text)}")
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Opened WhatsApp compose for $digits")
    }

    private fun prefillSms(phone: String, text: String): ToolExecResult {
        val clean = phone.trim()
        if (clean.isEmpty()) return ToolExecResult(false, "Missing SMS recipient phone number")
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", clean, null))
            .putExtra("sms_body", text)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Opened SMS draft for $clean")
    }

    private fun prefillEmail(to: String, subject: String, body: String): ToolExecResult {
        val clean = to.trim()
        if (clean.isEmpty()) return ToolExecResult(false, "Missing email recipient address")
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", clean, null))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Opened email composer for $clean")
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

    private fun setDoNotDisturb(mode: String): ToolExecResult {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            return ToolExecResult(false, "Do Not Disturb access not granted yet. Opened Settings — grant Vole permission, then retry.")
        }
        val filter = when (mode.lowercase().trim()) {
            "off", "all", "disable", "false" -> NotificationManager.INTERRUPTION_FILTER_ALL
            "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            else -> NotificationManager.INTERRUPTION_FILTER_NONE
        }
        nm.setInterruptionFilter(filter)
        val label = when (filter) {
            NotificationManager.INTERRUPTION_FILTER_ALL -> "OFF"
            NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "PRIORITY ONLY"
            NotificationManager.INTERRUPTION_FILTER_ALARMS -> "ALARMS ONLY"
            else -> "ON (Total Silence)"
        }
        return ToolExecResult(true, "Do Not Disturb set to $label")
    }

    private fun openSettingsPanel(panel: String): ToolExecResult {
        val action = when (panel.lowercase().trim()) {
            "wifi", "internet" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
            "volume", "sound" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
            "bluetooth", "bt" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "dnd", "zen" -> Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return ToolExecResult(true, "Opened ${panel.ifBlank { "system" }} settings")
    }

    private fun lookupContact(query: String): ToolExecResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return ToolExecResult(false, "Missing contact query")
        val hasPerm = androidx.core.content.ContextCompat.checkSelfPermission(
            ctx,
            android.Manifest.permission.READ_CONTACTS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasPerm) {
            return ToolExecResult(false, "READ_CONTACTS permission not granted yet. Approve contacts permission and retry.")
        }
        val projection = arrayOf(
            android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val matches = linkedMapOf<String, String>()
        val country = java.util.Locale.getDefault().country.ifBlank { "IN" }
        ctx.contentResolver.query(
            android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            arrayOf("%$cleanQuery%"),
            "${android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && matches.size < 8) {
                val display = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                val rawNum = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                if (display.isNotEmpty() && rawNum.isNotEmpty()) {
                    val e164 = android.telephony.PhoneNumberUtils.formatNumberToE164(rawNum, country)
                        ?: rawNum.filter { it.isDigit() || it == '+' }
                    if (e164.isNotEmpty()) matches["$display|$e164"] = "$display ($e164)"
                }
            }
        }
        return if (matches.isEmpty()) {
            ToolExecResult(false, "No contact found matching '$cleanQuery'")
        } else {
            ToolExecResult(true, matches.values.joinToString("\n"))
        }
    }
}
