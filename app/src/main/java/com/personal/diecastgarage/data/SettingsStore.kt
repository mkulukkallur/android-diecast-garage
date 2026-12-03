package com.personal.diecastgarage.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** API key and options, encrypted with a key held in the Android Keystore. Never leaves the phone. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "secure_settings",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    var apiKey: String?
        get() = prefs.getString(KEY_API, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit().apply {
            if (value.isNullOrBlank()) remove(KEY_API) else putString(KEY_API, value.trim())
        }.apply()

    var opusFallback: Boolean
        get() = prefs.getBoolean(KEY_FALLBACK, true)
        set(value) = prefs.edit().putBoolean(KEY_FALLBACK, value).apply()

    /** Valuation: check possibly valuable cars against web sales. */
    var valueWebSearch: Boolean
        get() = prefs.getBoolean(KEY_VALUE_WEB, true)
        set(value) = prefs.edit().putBoolean(KEY_VALUE_WEB, value).apply()

    /** Valuation: quick estimates at or above this (USD) are checked on the web. */
    var valueSearchThreshold: Float
        get() = prefs.getFloat(KEY_VALUE_THRESHOLD, 5f)
        set(value) = prefs.edit().putFloat(KEY_VALUE_THRESHOLD, value).apply()

    /** Valuation: values older than this many days are refreshed by "Update values". */
    var valueStaleDays: Int
        get() = prefs.getInt(KEY_VALUE_STALE, 90)
        set(value) = prefs.edit().putInt(KEY_VALUE_STALE, value).apply()

    private companion object {
        const val KEY_API = "anthropic_api_key"
        const val KEY_FALLBACK = "opus_fallback"
        const val KEY_VALUE_WEB = "value_web_search"
        const val KEY_VALUE_THRESHOLD = "value_search_threshold"
        const val KEY_VALUE_STALE = "value_stale_days"
    }
}
