package com.rommyapps.empiredroid

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

object EmpirePrefs {
    const val NAME = "empire"
    const val SETTINGS = "settings"
    const val GAME = "game"
    const val LAYOUT = "layout"
    const val LAST_PLAY = "lastPlay"
    const val PENDING_PHYSX = "pendingPhysx"
    const val LAUNCH_STARTED = "launchStarted"
    const val LAUNCH_OK = "launchOk"
    const val FALLBACK_NOTE = "fallbackNote"
    const val DRIVER_APPLIED = "driverApplied"
    const val SCOPE = "scope"
    const val LANG = "lang"

    fun of(context: Context): SharedPreferences = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun settings(context: Context): JSONObject =
        runCatching { JSONObject(of(context).getString(SETTINGS, null) ?: "{}") }.getOrDefault(JSONObject())

    fun saveSettings(context: Context, s: JSONObject) { of(context).edit().putString(SETTINGS, s.toString()).apply() }
}
