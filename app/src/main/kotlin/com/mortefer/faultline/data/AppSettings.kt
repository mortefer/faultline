package com.mortefer.faultline.data

import android.content.Context

/** What the settings screen edits. */
data class Settings(
    /** Full SSID (`VAS6154-<serial>`), or just the prefix to accept any VNCI hotspot. */
    val ssid: String = AppSettings.SSID_PREFIX,
    val password: String = AppSettings.FACTORY_PASSWORD,
    val demo: Boolean = false,
    /** Read every module's identification during the scan (slower); otherwise on demand. */
    val identDuringScan: Boolean = false,
)

/**
 * Settings in the app's private SharedPreferences (no backup: `allowBackup=false`). The password is the
 * VNCI's hotspot password, factory value 12345678; it is stored as plain text in app-private storage.
 */
class AppSettings(
    context: Context,
) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load() =
        Settings(
            ssid = prefs.getString(KEY_SSID, null) ?: SSID_PREFIX,
            password = prefs.getString(KEY_PASSWORD, null) ?: FACTORY_PASSWORD,
            demo = prefs.getBoolean(KEY_DEMO, false),
            identDuringScan = prefs.getBoolean(KEY_IDENT_DURING_SCAN, false),
        )

    fun save(settings: Settings) {
        prefs
            .edit()
            .putString(KEY_SSID, settings.ssid.trim())
            .putString(KEY_PASSWORD, settings.password)
            .putBoolean(KEY_DEMO, settings.demo)
            .putBoolean(KEY_IDENT_DURING_SCAN, settings.identDuringScan)
            .apply()
    }

    companion object {
        const val SSID_PREFIX = "VAS6154"
        const val FACTORY_PASSWORD = "12345678"
        private const val KEY_SSID = "ssid"
        private const val KEY_PASSWORD = "password"
        private const val KEY_DEMO = "demo"
        private const val KEY_IDENT_DURING_SCAN = "identDuringScan"
    }
}
