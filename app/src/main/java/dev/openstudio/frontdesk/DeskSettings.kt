package dev.openstudio.frontdesk

import android.content.Context

object DeskSettings {
    private lateinit var app: Context
    fun init(context: Context) { app = context.applicationContext }
    private fun prefs() = app.getSharedPreferences("frontdesk", Context.MODE_PRIVATE)
    fun config(): DeskConfig = runCatching { DeskConfig.parse(prefs().getString("config", "")!!) }.getOrDefault(DeskConfig())
    fun save(config: DeskConfig) { prefs().edit().putString("config", DeskConfig.encode(config)).apply() }
    // Verification is scoped to firmware. Test mode never claims hardware support.
    var verified: Boolean
        get() = prefs().getString("verified_firmware", "") == android.os.Build.FINGERPRINT
        set(value) { prefs().edit().putString("verified_firmware", if (value) android.os.Build.FINGERPRINT else "").apply() }
    var testMode: Boolean
        get() = prefs().getBoolean("test_mode", false)
        set(value) { prefs().edit().putBoolean("test_mode", value).apply() }
    var enabled: Boolean
        get() = prefs().getBoolean("enabled", false)
        set(value) { prefs().edit().putBoolean("enabled", value).apply() }
    fun blocked(number: String): Boolean = DeskConfig.normalize(number)?.let { it in prefs().getStringSet("blocked", emptySet()).orEmpty() } == true
    fun block(number: String) {
        val normalized = DeskConfig.normalize(number) ?: return
        prefs().edit().putStringSet("blocked", prefs().getStringSet("blocked", emptySet()).orEmpty() + normalized).apply()
    }
    fun clearBlocked() { prefs().edit().remove("blocked").apply() }
}
