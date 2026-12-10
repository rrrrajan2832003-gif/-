package com.example

import android.content.SharedPreferences

/**
 * Configurable Shake Action preference store.
 */
object ScreenOffGestureHelper {

    const val PREF_SHAKE_ACTION = "shake_configured_action"
    const val PREF_SHAKE_SCREEN_OFF_ENABLED = "shake_screen_off_enabled"

    data class QuickTriggerAction(
        val id: String,
        val label: String
    )

    val SHAKE_ACTION_OPTIONS: List<QuickTriggerAction> = listOf(
        QuickTriggerAction("flashlight", "Flashlight"),
        QuickTriggerAction("audio_record", "MP3 Recorder"),
        QuickTriggerAction("floating_music", "Floating Music"),
        QuickTriggerAction("find_song", "Find Song"),
        QuickTriggerAction("floating_notes", "Quick Note")
    )

    fun resolveLabel(actionId: String): String {
        return SHAKE_ACTION_OPTIONS.firstOrNull { it.id == actionId }?.label
            ?: if (actionId == "none") "Disabled (None)" else resolveShortcutShortLabel(actionId)
    }

    fun getShakeAction(prefs: SharedPreferences): String {
        return prefs.getString(PREF_SHAKE_ACTION, "flashlight")
            ?.takeIf { it.isNotBlank() }
            ?: "flashlight"
    }

    fun setShakeAction(prefs: SharedPreferences, actionId: String) {
        prefs.edit().putString(PREF_SHAKE_ACTION, actionId).apply()
    }

    fun isShakeScreenOffEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(PREF_SHAKE_SCREEN_OFF_ENABLED, true)

    fun setShakeScreenOffEnabled(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit().putBoolean(PREF_SHAKE_SCREEN_OFF_ENABLED, enabled).apply()
    }
}
