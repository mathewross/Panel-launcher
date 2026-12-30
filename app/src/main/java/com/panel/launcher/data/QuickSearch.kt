package com.panel.launcher.data

import android.content.Intent
import android.provider.Settings
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/** Extra results for the app panel's search: a calculator and shortcuts into Android settings. */
object QuickSearch {

    // ------------------------------------------------------------------ calculator

    /** "12*7.5" → "90". Null if the text isn't a sum (needs a number and an operator). */
    fun calculate(input: String): String? {
        val s = input.replace('×', '*').replace('÷', '/').replace(',', '.').replace(" ", "")
        if (s.length < 3 || s.none { it.isDigit() } || s.none { it in "+-*/^%" }) return null
        if (s.any { !(it.isDigit() || it in ".+-*/^%()") }) return null
        return runCatching {
            val p = Parser(s)
            val v = p.expr()
            if (p.pos != s.length || v.isNaN() || v.isInfinite()) null else format(v)
        }.getOrNull()
    }

    private fun format(v: Double): String =
        if (abs(v - floor(v)) < 1e-9 && abs(v) < 1e15) v.toLong().toString()
        else "%.10g".format(v).trimEnd('0').trimEnd('.').let { if (it.contains('e')) it else it }

    /** Small recursive-descent parser: + - * / % ^ and brackets. */
    private class Parser(val s: String) {
        var pos = 0
        fun expr(): Double {
            var v = term()
            while (pos < s.length && (s[pos] == '+' || s[pos] == '-')) {
                val op = s[pos++]
                val r = term()
                v = if (op == '+') v + r else v - r
            }
            return v
        }
        fun term(): Double {
            var v = power()
            while (pos < s.length && (s[pos] == '*' || s[pos] == '/' || s[pos] == '%')) {
                val op = s[pos++]
                // "50%" on its own means 0.5
                if (op == '%' && (pos >= s.length || s[pos] in "+-*/)")) { v /= 100; continue }
                val r = power()
                v = when (op) { '*' -> v * r; '/' -> v / r; else -> v % r }
            }
            return v
        }
        fun power(): Double {
            val b = unary()
            if (pos < s.length && s[pos] == '^') { pos++; return b.pow(power()) }
            return b
        }
        fun unary(): Double {
            if (pos < s.length && s[pos] == '-') { pos++; return -unary() }
            if (pos < s.length && s[pos] == '+') { pos++; return unary() }
            return atom()
        }
        fun atom(): Double {
            if (pos < s.length && s[pos] == '(') {
                pos++
                val v = expr()
                if (pos < s.length && s[pos] == ')') pos++ else error("missing )")
                return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            return s.substring(start, pos).toDouble()
        }
    }

    // ------------------------------------------------------------------ settings shortcuts

    data class SettingShortcut(val label: String, val keywords: List<String>, val intent: () -> Intent)

    val settings: List<SettingShortcut> = listOf(
        SettingShortcut("Wi-Fi", listOf("wifi", "wi-fi", "internet", "network")) { Intent(Settings.ACTION_WIFI_SETTINGS) },
        SettingShortcut("Bluetooth", listOf("bluetooth", "bt", "headphones")) { Intent(Settings.ACTION_BLUETOOTH_SETTINGS) },
        SettingShortcut("Mobile data", listOf("data", "mobile", "sim", "cellular")) { Intent(Settings.ACTION_DATA_USAGE_SETTINGS) },
        SettingShortcut("Battery", listOf("battery", "power", "charging")) { Intent(Intent.ACTION_POWER_USAGE_SUMMARY) },
        SettingShortcut("Display & brightness", listOf("display", "brightness", "screen", "dark mode")) { Intent(Settings.ACTION_DISPLAY_SETTINGS) },
        SettingShortcut("Sound & vibration", listOf("sound", "volume", "ringtone", "vibration")) { Intent(Settings.ACTION_SOUND_SETTINGS) },
        SettingShortcut("Notifications", listOf("notifications")) { Intent("android.settings.NOTIFICATION_SETTINGS") },
        SettingShortcut("Modes & Do Not Disturb", listOf("dnd", "do not disturb", "modes", "focus", "bedtime")) { Intent("android.settings.ZEN_MODE_SETTINGS") },
        SettingShortcut("Location", listOf("location", "gps")) { Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
        SettingShortcut("Apps", listOf("apps", "applications", "default apps")) { Intent(Settings.ACTION_APPLICATION_SETTINGS) },
        SettingShortcut("Storage", listOf("storage", "space")) { Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS) },
        SettingShortcut("Security & privacy", listOf("security", "privacy", "fingerprint", "face unlock", "password", "lock")) { Intent(Settings.ACTION_SECURITY_SETTINGS) },
        SettingShortcut("Airplane mode", listOf("airplane", "aeroplane", "flight")) { Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS) },
        SettingShortcut("NFC & payments", listOf("nfc", "pay", "wallet", "contactless")) { Intent(Settings.ACTION_NFC_SETTINGS) },
        SettingShortcut("Accessibility", listOf("accessibility")) { Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) },
        SettingShortcut("Date & time", listOf("date", "time", "time zone")) { Intent(Settings.ACTION_DATE_SETTINGS) },
        SettingShortcut("Wallpaper & style", listOf("wallpaper", "theme", "style", "colours", "colors")) { Intent(Intent.ACTION_SET_WALLPAPER) },
    )

    fun matchSettings(q: String, max: Int = 3): List<SettingShortcut> {
        val query = q.trim().lowercase()
        if (query.length < 2) return emptyList()
        return settings.filter { s ->
            s.label.lowercase().contains(query) || s.keywords.any { it.startsWith(query) }
        }.take(max)
    }
}
