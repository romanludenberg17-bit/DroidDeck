package com.rommyapps.empiredroid

import android.content.Context

/** The player's language, chosen on the welcome screen and shared by the WebView and native messages. */
object Lang {
    @JvmStatic @Volatile var english = false
        private set

    fun load(context: Context): String? {
        val saved = EmpirePrefs.of(context).getString(EmpirePrefs.LANG, null)
        english = saved == "en"
        return saved
    }

    fun set(context: Context, lang: String) {
        val value = if (lang == "en") "en" else "ru"
        EmpirePrefs.of(context).edit().putString(EmpirePrefs.LANG, value).apply()
        english = value == "en"
        com.droiddeck.launcher.core.AppLanguage.setChosen(context, value)
    }

    @JvmStatic fun t(ru: String, en: String): String = if (english) en else ru
}
