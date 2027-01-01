package com.motarjama.cinema.data

import android.content.Context

class CinemaSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getApiKey(): String = prefs.getString(KEY_GEMINI_API, "").orEmpty().trim()

    fun saveApiKey(key: String) {
        prefs.edit().putString(KEY_GEMINI_API, key.trim()).apply()
    }

    fun getLastUrl(): String =
        prefs.getString(KEY_LAST_URL, DEFAULT_HOME_URL).orEmpty().ifBlank { DEFAULT_HOME_URL }

    fun saveLastUrl(url: String) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            prefs.edit().putString(KEY_LAST_URL, url).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "motarjama_cinema_prefs"
        private const val KEY_GEMINI_API = "gemini_api_key"
        private const val KEY_LAST_URL = "last_url"
        const val DEFAULT_HOME_URL = "https://www.google.com"
    }
}
